mod aes_gcm;
mod key_vault;
mod napi_sys;
mod sha256;

use core::ffi::{c_char, c_void};
use core::ptr;

use napi_sys::{
    napi_create_buffer_copy, napi_create_function, napi_create_string_utf8, napi_get_buffer_info,
    napi_get_cb_info, napi_get_value_int32, napi_get_value_string_utf8, napi_set_named_property,
    napi_throw_error, NapiCallback, NapiCallbackInfo, NapiEnv, NapiValue, NAPI_OK,
};
use sha256::{secure_zero, sha256_hex};

unsafe fn read_utf8(env: NapiEnv, val: NapiValue) -> Option<String> {
    let mut len = 0usize;
    if napi_get_value_string_utf8(env, val, ptr::null_mut(), 0, &mut len) != NAPI_OK {
        return None;
    }
    let mut buf = vec![0u8; len + 1];
    let mut copied = 0usize;
    if napi_get_value_string_utf8(
        env,
        val,
        buf.as_mut_ptr() as *mut c_char,
        buf.len(),
        &mut copied,
    ) != NAPI_OK
    {
        return None;
    }
    buf.truncate(copied);
    String::from_utf8(buf).ok()
}

unsafe fn read_buffer(env: NapiEnv, val: NapiValue) -> Option<&'static [u8]> {
    let mut data: *mut c_void = ptr::null_mut();
    let mut len = 0usize;
    if napi_get_buffer_info(env, val, &mut data, &mut len) != NAPI_OK {
        return None;
    }
    if len == 0 {
        return Some(&[]);
    }
    if data.is_null() {
        return None;
    }
    Some(core::slice::from_raw_parts(data as *const u8, len))
}

unsafe fn create_str(env: NapiEnv, s: &str) -> NapiValue {
    let mut out: NapiValue = ptr::null_mut();
    napi_create_string_utf8(env, s.as_ptr() as *const c_char, s.len(), &mut out);
    out
}

unsafe extern "C" fn fn_random_hex(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 1usize;
    let mut argv = [ptr::null_mut(); 1];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 1
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let mut byte_count = 0i32;
    if napi_get_value_int32(env, argv[0], &mut byte_count) != NAPI_OK || byte_count <= 0 {
        napi_throw_error(env, "invalid random length");
        return ptr::null_mut();
    }
    match key_vault::random_hex(byte_count as usize) {
        Some(mut hex) => {
            let out = create_str(env, &hex);
            secure_zero(hex.as_bytes_mut());
            out
        }
        None => {
            napi_throw_error(env, "random generation failed");
            ptr::null_mut()
        }
    }
}

unsafe extern "C" fn fn_sha256_hex(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 1usize;
    let mut argv = [ptr::null_mut(); 1];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 1
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let Some(bytes) = read_buffer(env, argv[0]) else {
        napi_throw_error(env, "expected Buffer input");
        return ptr::null_mut();
    };
    let hex = sha256_hex(bytes);
    create_str(env, &hex)
}

unsafe extern "C" fn fn_sign_request(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 7usize;
    let mut argv = [ptr::null_mut(); 7];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 7
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let (
        Some(method),
        Some(encoded_path),
        Some(sorted_query),
        Some(body_hash),
        Some(ts),
        Some(nonce),
        Some(random_hex),
    ) = (
        read_utf8(env, argv[0]),
        read_utf8(env, argv[1]),
        read_utf8(env, argv[2]),
        read_utf8(env, argv[3]),
        read_utf8(env, argv[4]),
        read_utf8(env, argv[5]),
        read_utf8(env, argv[6]),
    )
    else {
        napi_throw_error(env, "invalid string arguments");
        return ptr::null_mut();
    };
    let sig = key_vault::sign_request(
        &method,
        &encoded_path,
        &sorted_query,
        &body_hash,
        &ts,
        &nonce,
        &random_hex,
    );
    create_str(env, &sig)
}

unsafe extern "C" fn fn_encrypt_request(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 6usize;
    let mut argv = [ptr::null_mut(); 6];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 6
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let (Some(random_hex), Some(method), Some(encoded_path), Some(ts), Some(nonce), Some(plain)) = (
        read_utf8(env, argv[0]),
        read_utf8(env, argv[1]),
        read_utf8(env, argv[2]),
        read_utf8(env, argv[3]),
        read_utf8(env, argv[4]),
        read_buffer(env, argv[5]),
    ) else {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    };
    match key_vault::encrypt_request(&random_hex, &method, &encoded_path, &ts, &nonce, plain) {
        Some(enc) => create_str(env, &enc),
        None => {
            napi_throw_error(env, "encrypt failed");
            ptr::null_mut()
        }
    }
}

unsafe extern "C" fn fn_decrypt_response(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 2usize;
    let mut argv = [ptr::null_mut(); 2];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 2
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let (Some(random_hex), Some(enc_data)) = (read_utf8(env, argv[0]), read_utf8(env, argv[1]))
    else {
        napi_throw_error(env, "invalid string arguments");
        return ptr::null_mut();
    };
    match key_vault::decrypt_response(&random_hex, &enc_data) {
        Some(mut plain) => {
            let mut out: NapiValue = ptr::null_mut();
            let src = if plain.is_empty() {
                ptr::null()
            } else {
                plain.as_ptr() as *const c_void
            };
            let rc = napi_create_buffer_copy(env, plain.len(), src, ptr::null_mut(), &mut out);
            secure_zero(&mut plain);
            if rc != NAPI_OK {
                napi_throw_error(env, "buffer allocation failed");
                return ptr::null_mut();
            }
            out
        }
        None => {
            napi_throw_error(env, "decrypt failed");
            ptr::null_mut()
        }
    }
}

unsafe fn export_fn(env: NapiEnv, exports: NapiValue, name: &str, cb: NapiCallback) {
    let mut c_name = Vec::with_capacity(name.len() + 1);
    c_name.extend_from_slice(name.as_bytes());
    c_name.push(0);
    let mut func: NapiValue = ptr::null_mut();
    if napi_create_function(
        env,
        c_name.as_ptr() as *const c_char,
        name.len(),
        cb,
        ptr::null_mut(),
        &mut func,
    ) == NAPI_OK
    {
        napi_set_named_property(env, exports, c_name.as_ptr() as *const c_char, func);
    }
}

unsafe extern "C" fn fn_sha256_base64(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 1usize;
    let mut argv = [ptr::null_mut(); 1];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 1
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let Some(bytes) = read_buffer(env, argv[0]) else {
        napi_throw_error(env, "expected Buffer input");
        return ptr::null_mut();
    };
    let out = key_vault::sha256_base64(bytes);
    create_str(env, &out)
}

unsafe extern "C" fn fn_sign_gateway(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 8usize;
    let mut argv = [ptr::null_mut(); 8];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 8
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let (
        Some(method),
        Some(encoded_path),
        Some(canonical_query),
        Some(body_sha256_b64),
        Some(timestamp),
        Some(nonce),
        Some(as_value),
        Some(secret),
    ) = (
        read_utf8(env, argv[0]),
        read_utf8(env, argv[1]),
        read_utf8(env, argv[2]),
        read_utf8(env, argv[3]),
        read_utf8(env, argv[4]),
        read_utf8(env, argv[5]),
        read_utf8(env, argv[6]),
        read_utf8(env, argv[7]),
    )
    else {
        napi_throw_error(env, "invalid string arguments");
        return ptr::null_mut();
    };
    let sig = key_vault::sign_gateway(
        &method,
        &encoded_path,
        &canonical_query,
        &body_sha256_b64,
        &timestamp,
        &nonce,
        &as_value,
        &secret,
    );
    create_str(env, &sig)
}

unsafe extern "C" fn fn_decrypt_legacy_gateway(env: NapiEnv, info: NapiCallbackInfo) -> NapiValue {
    let mut argc = 2usize;
    let mut argv = [ptr::null_mut(); 2];
    if napi_get_cb_info(env, info, &mut argc, argv.as_mut_ptr(), ptr::null_mut(), ptr::null_mut())
        != NAPI_OK
        || argc < 2
    {
        napi_throw_error(env, "invalid arguments");
        return ptr::null_mut();
    }
    let (Some(full_key), Some(enc_data)) = (read_utf8(env, argv[0]), read_utf8(env, argv[1])) else {
        napi_throw_error(env, "invalid string arguments");
        return ptr::null_mut();
    };
    match key_vault::decrypt_legacy_gateway(&full_key, &enc_data) {
        Some(mut plain) => {
            let mut out: NapiValue = ptr::null_mut();
            let src = if plain.is_empty() {
                ptr::null()
            } else {
                plain.as_ptr() as *const c_void
            };
            let rc = napi_create_buffer_copy(env, plain.len(), src, ptr::null_mut(), &mut out);
            secure_zero(&mut plain);
            if rc != NAPI_OK {
                napi_throw_error(env, "buffer allocation failed");
                return ptr::null_mut();
            }
            out
        }
        None => {
            napi_throw_error(env, "decrypt failed");
            ptr::null_mut()
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn napi_register_module_v1(env: NapiEnv, exports: NapiValue) -> NapiValue {
    export_fn(env, exports, "nativeRandomHex", fn_random_hex);
    export_fn(env, exports, "nativeSha256Hex", fn_sha256_hex);
    export_fn(env, exports, "nativeSignRequest", fn_sign_request);
    export_fn(env, exports, "nativeEncryptRequest", fn_encrypt_request);
    export_fn(env, exports, "nativeDecryptResponse", fn_decrypt_response);
    export_fn(env, exports, "nativeSha256Base64", fn_sha256_base64);
    export_fn(env, exports, "nativeSignGateway", fn_sign_gateway);
    export_fn(
        env,
        exports,
        "nativeDecryptLegacyGateway",
        fn_decrypt_legacy_gateway,
    );
    exports
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::aes_gcm::{aes_128_gcm_decrypt, aes_128_gcm_encrypt, base64url_decode, base64url_encode};
    use crate::sha256::{bytes_to_hex, hmac_sha256};

    #[test]
    fn sha256_and_hmac_vectors() {
        assert_eq!(
            sha256_hex(b""),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        // RFC 4231 Test Case 2
        let mac = hmac_sha256(b"Jefe", b"what do ya want for nothing?");
        assert_eq!(
            bytes_to_hex(&mac),
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        );
    }

    #[test]
    fn aes_gcm_and_aad_roundtrip() {
        let key = [0x11u8; 16];
        let iv = [0x22u8; 12];
        let aad = b"req|POST|/api/test|1735300000000|nonce|desktop";
        let plain = "你好🎵".as_bytes();
        let (ct, tag) = aes_128_gcm_encrypt(&key, &iv, aad, plain);
        assert_eq!(aes_128_gcm_decrypt(&key, &iv, aad, &ct, &tag).unwrap(), plain);
        assert!(aes_128_gcm_decrypt(&key, &iv, b"wrong-aad", &ct, &tag).is_none());
        let b64 = base64url_encode(&ct);
        assert_eq!(base64url_decode(&b64).unwrap(), ct);
    }

    #[test]
    fn pepper_vault_and_request_roundtrip() {
        let r = key_vault::random_hex(64).unwrap();
        assert_eq!(r.len(), 128);
        let sig1 = key_vault::sign_request("GET", "/api/a", "a=1&b=2", &sha256_hex(b""), "1735300000000", "n1", &r);
        let sig2 = key_vault::sign_request("GET", "/api/b", "a=1&b=2", &sha256_hex(b""), "1735300000000", "n1", &r);
        assert_eq!(sig1.len(), 64);
        assert_ne!(sig1, sig2);

        let key = [0x55u8; 32];
        let enc = key_vault::encrypt_request_with_key(&key, &r, "POST", "/api/echo", "1735300000000", "n1", b"{\"x\":1}").unwrap();
        assert!(!enc.is_empty());
        assert!(key_vault::decrypt_response_with_key(&key, &r, &enc).is_none());
    }

    #[test]
    fn gateway_sign_and_legacy_decrypt_vectors() {
        assert_eq!(key_vault::sha256_base64(b""), "");
        assert_eq!(
            key_vault::sha256_base64(b"{\"amount\":100}"),
            "TUu+Wcaq0iRCzeGZpqil8DRAX814+1qBwk7ySd4cRfE="
        );
        let sig = key_vault::sign_gateway(
            "GET",
            "/kg-service/search",
            "keywords=a+b&res-dec=1&type=special",
            "",
            "1700000000000",
            "abcdef",
            "yixivip",
            "test-secret",
        );
        assert_eq!(sig, "1JlpR/+p8WwArz+i+sMlXuYDWQ8U/N7py1keCyX4XzM=");

        // Default secret/as fallback when empty
        let default_sig = key_vault::sign_gateway("GET", "/a", "", "", "1700000000000", "abc", "", "");
        let explicit_sig = key_vault::sign_gateway(
            "GET",
            "/a",
            "",
            "",
            "1700000000000",
            "abc",
            "yixivip",
            "partialypartialypartialypartialy",
        );
        assert_eq!(default_sig, explicit_sig);

        // Legacy gateway decrypt roundtrip
        let full_key = key_vault::random_hex(64).unwrap();
        let mut enc_full = hmac_sha256(b"pisamusicpartial", full_key.as_bytes());
        let mut aes_key = [0u8; 16];
        aes_key.copy_from_slice(&enc_full[..16]);
        let iv = [0x33u8; 12];
        let (ct, tag) = aes_128_gcm_encrypt(&aes_key, &iv, &[], "你好🎵".as_bytes());
        let mut combined = Vec::with_capacity(12 + ct.len() + 16);
        combined.extend_from_slice(&iv);
        combined.extend_from_slice(&ct);
        combined.extend_from_slice(&tag);
        let enc_b64 = base64url_encode(&combined);
        let dec = key_vault::decrypt_legacy_gateway(&full_key, &enc_b64).unwrap();
        assert_eq!(dec, "你好🎵".as_bytes());
        secure_zero(&mut enc_full);
    }
}
