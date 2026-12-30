use std::sync::OnceLock;

use crate::aes_gcm::{
    aes_128_gcm_decrypt, aes_128_gcm_encrypt, base64_encode, base64url_decode, base64url_encode,
    random_bytes,
};
use crate::sha256::{bytes_to_hex, hmac_sha256, secure_zero, sha256};

include!(concat!(env!("OUT_DIR"), "/generated_pepper.rs"));

fn decode_xor_bytes(encoded: &[u8]) -> Vec<u8> {
    encoded
        .iter()
        .enumerate()
        .map(|(i, &b)| {
            // 防止 LLVM LTO 在编译期将混淆常量折叠回明文 .rdata。
            let k = core::hint::black_box(STR_XOR_KEY) ^ ((i as u8).wrapping_mul(17));
            core::hint::black_box(b) ^ k
        })
        .collect()
}

struct CachedKey {
    masked: [u8; 32],
    mask: [u8; 32],
}

fn reconstruct_pepper() -> [u8; 32] {
    let mut out = [0u8; 32];
    for i in 0..32 {
        let slot = PEPPER_PERM[i] as usize;
        let masked = if slot < 16 {
            PEPPER_PART_A[slot]
        } else {
            PEPPER_PART_B[slot - 16]
        };
        out[i] = (masked ^ PEPPER_XOR[i]).rotate_right(PEPPER_ROT[i] as u32);
    }
    out
}

pub fn derive_desktop_master_key(pepper: &[u8; 32], app_id: &str) -> [u8; 32] {
    let mut data = format!("{}|desktop|v2", app_id.trim());
    let key = hmac_sha256(pepper, data.as_bytes());
    secure_zero(unsafe { data.as_bytes_mut() });
    key
}

fn with_master_key<R, F: FnOnce(&[u8; 32]) -> R>(f: F) -> R {
    static CACHE: OnceLock<CachedKey> = OnceLock::new();
    let cached = CACHE.get_or_init(|| {
        let mut pepper = reconstruct_pepper();
        let mut raw = derive_desktop_master_key(&pepper, DESKTOP_APP_ID);
        secure_zero(&mut pepper);

        let mut mask = [0u8; 32];
        if !random_bytes(&mut mask) {
            for i in 0..32 {
                mask[i] = 0xa5u8 ^ (i as u8).wrapping_mul(13);
            }
        }
        let mut masked = [0u8; 32];
        for i in 0..32 {
            masked[i] = raw[i] ^ mask[i];
        }
        secure_zero(&mut raw);
        CachedKey { masked, mask }
    });

    let mut key = [0u8; 32];
    for i in 0..32 {
        key[i] = cached.masked[i] ^ cached.mask[i];
    }
    let result = f(&key);
    secure_zero(&mut key);
    result
}

fn derive_sub_key(master_key: &[u8; 32], label: &str, random_hex: &str) -> [u8; 32] {
    let mut input = format!("{label}|{random_hex}");
    let out = hmac_sha256(master_key, input.as_bytes());
    secure_zero(unsafe { input.as_bytes_mut() });
    out
}

pub fn random_hex(byte_count: usize) -> Option<String> {
    if byte_count == 0 || byte_count > 256 {
        return None;
    }
    let mut buf = vec![0u8; byte_count];
    if !random_bytes(&mut buf) {
        return None;
    }
    let hex = bytes_to_hex(&buf);
    secure_zero(&mut buf);
    Some(hex)
}

pub fn sign_request_with_key(
    master_key: &[u8; 32],
    method: &str,
    encoded_path: &str,
    sorted_encoded_query: &str,
    body_hash_hex: &str,
    ts: &str,
    nonce: &str,
    random_hex: &str,
) -> String {
    let mut sign_key = derive_sub_key(master_key, "sign", random_hex);
    let mut canonical = format!(
        "{}\n{}\n{}\n{}\n{}\n{}\ndesktop",
        method.to_ascii_uppercase(),
        encoded_path,
        sorted_encoded_query,
        body_hash_hex,
        ts,
        nonce
    );
    let mut mac = hmac_sha256(&sign_key, canonical.as_bytes());
    let hex = bytes_to_hex(&mac);
    secure_zero(&mut sign_key);
    secure_zero(&mut mac);
    secure_zero(unsafe { canonical.as_bytes_mut() });
    hex
}

pub fn encrypt_request_with_key(
    master_key: &[u8; 32],
    random_hex: &str,
    method: &str,
    encoded_path: &str,
    ts: &str,
    nonce: &str,
    plain_utf8: &[u8],
) -> Option<String> {
    let mut enc_full = derive_sub_key(master_key, "enc", random_hex);
    let mut aes_key = [0u8; 16];
    aes_key.copy_from_slice(&enc_full[..16]);
    secure_zero(&mut enc_full);

    let mut iv = [0u8; 12];
    if !random_bytes(&mut iv) {
        secure_zero(&mut aes_key);
        return None;
    }

    let aad = format!(
        "req|{}|{}|{}|{}|desktop",
        method.to_ascii_uppercase(),
        encoded_path,
        ts,
        nonce
    );
    let (mut cipher, mut tag) = aes_128_gcm_encrypt(&aes_key, &iv, aad.as_bytes(), plain_utf8);

    let mut combined = Vec::with_capacity(12 + cipher.len() + 16);
    combined.extend_from_slice(&iv);
    combined.extend_from_slice(&cipher);
    combined.extend_from_slice(&tag);
    let encoded = base64url_encode(&combined);

    secure_zero(&mut aes_key);
    secure_zero(&mut iv);
    secure_zero(&mut tag);
    secure_zero(&mut cipher);
    secure_zero(&mut combined);
    Some(encoded)
}

pub fn decrypt_response_with_key(
    master_key: &[u8; 32],
    random_hex: &str,
    enc_data_b64url: &str,
) -> Option<Vec<u8>> {
    let raw = base64url_decode(enc_data_b64url)?;
    if raw.len() < 28 {
        return None;
    }
    let mut enc_full = derive_sub_key(master_key, "enc", random_hex);
    let mut aes_key = [0u8; 16];
    aes_key.copy_from_slice(&enc_full[..16]);
    secure_zero(&mut enc_full);

    let mut iv = [0u8; 12];
    iv.copy_from_slice(&raw[..12]);
    let cipher = &raw[12..raw.len() - 16];
    let mut tag = [0u8; 16];
    tag.copy_from_slice(&raw[raw.len() - 16..]);
    let aad = format!("resp|{random_hex}|desktop");

    let result = aes_128_gcm_decrypt(&aes_key, &iv, aad.as_bytes(), cipher, &tag);
    secure_zero(&mut aes_key);
    secure_zero(&mut iv);
    secure_zero(&mut tag);
    result
}

pub fn sign_request(
    method: &str,
    encoded_path: &str,
    sorted_encoded_query: &str,
    body_hash_hex: &str,
    ts: &str,
    nonce: &str,
    random_hex: &str,
) -> String {
    with_master_key(|key| {
        sign_request_with_key(
            key,
            method,
            encoded_path,
            sorted_encoded_query,
            body_hash_hex,
            ts,
            nonce,
            random_hex,
        )
    })
}

pub fn encrypt_request(
    random_hex: &str,
    method: &str,
    encoded_path: &str,
    ts: &str,
    nonce: &str,
    plain_utf8: &[u8],
) -> Option<String> {
    with_master_key(|key| {
        encrypt_request_with_key(key, random_hex, method, encoded_path, ts, nonce, plain_utf8)
    })
}

pub fn decrypt_response(random_hex: &str, enc_data_b64url: &str) -> Option<Vec<u8>> {
    with_master_key(|key| decrypt_response_with_key(key, random_hex, enc_data_b64url))
}

pub fn sha256_base64(data: &[u8]) -> String {
    if data.is_empty() {
        return String::new();
    }
    let mut digest = sha256(data);
    let out = base64_encode(&digest);
    secure_zero(&mut digest);
    out
}

pub fn sign_gateway(
    method: &str,
    encoded_path: &str,
    canonical_query: &str,
    body_sha256_b64: &str,
    timestamp: &str,
    nonce: &str,
    as_value: &str,
    secret: &str,
) -> String {
    let mut fallback_secret: Vec<u8> = if secret.trim().is_empty() {
        decode_xor_bytes(&DEFAULT_GW_SECRET_ENC)
    } else {
        Vec::new()
    };
    let mut fallback_as: Vec<u8> = if as_value.trim().is_empty() {
        decode_xor_bytes(&DEFAULT_GW_AS_ENC)
    } else {
        Vec::new()
    };
    let eff_secret: &[u8] = if fallback_secret.is_empty() {
        secret.as_bytes()
    } else {
        &fallback_secret
    };
    let eff_as: &str = if fallback_as.is_empty() {
        as_value
    } else {
        core::str::from_utf8(&fallback_as).unwrap_or("")
    };

    let mut canonical = format!(
        "v2\n{}\n{}\n{}\n{}\n{}\n{}\n{}",
        method.to_ascii_uppercase(),
        encoded_path,
        canonical_query,
        body_sha256_b64,
        timestamp,
        nonce,
        eff_as
    );
    let mut mac = hmac_sha256(eff_secret, canonical.as_bytes());
    let out = base64_encode(&mac);

    secure_zero(&mut mac);
    secure_zero(unsafe { canonical.as_bytes_mut() });
    if !fallback_secret.is_empty() {
        secure_zero(&mut fallback_secret);
    }
    if !fallback_as.is_empty() {
        secure_zero(&mut fallback_as);
    }
    out
}

pub fn decrypt_legacy_gateway(full_key_hex: &str, enc_data_b64url: &str) -> Option<Vec<u8>> {
    if full_key_hex.len() != 128 {
        return None;
    }
    let raw = base64url_decode(enc_data_b64url)?;
    if raw.len() < 28 {
        return None;
    }
    let mut secret = decode_xor_bytes(&LEGACY_GW_ENC_SECRET_ENC);
    let mut enc_full = hmac_sha256(&secret, full_key_hex.as_bytes());
    secure_zero(&mut secret);
    let mut aes_key = [0u8; 16];
    aes_key.copy_from_slice(&enc_full[..16]);
    secure_zero(&mut enc_full);

    let mut iv = [0u8; 12];
    iv.copy_from_slice(&raw[..12]);
    let cipher = &raw[12..raw.len() - 16];
    let mut tag = [0u8; 16];
    tag.copy_from_slice(&raw[raw.len() - 16..]);

    let result = aes_128_gcm_decrypt(&aes_key, &iv, &[], cipher, &tag);
    secure_zero(&mut aes_key);
    secure_zero(&mut iv);
    secure_zero(&mut tag);
    result
}
