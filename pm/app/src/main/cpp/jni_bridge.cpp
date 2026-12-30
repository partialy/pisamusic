#include <jni.h>

#include <cstdint>
#include <string>
#include <vector>

#include "aes_gcm.h"
#include "key_vault.h"
#include "sha256.h"

namespace {

std::string jstring_to_std(JNIEnv* env, jstring value) {
    if (!value) return "";
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

void throw_illegal_state(JNIEnv* env, const char* msg) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) {
        env->ThrowNew(cls, msg);
        env->DeleteLocalRef(cls);
    }
}

jstring native_random_hex(JNIEnv* env, jobject /*thiz*/, jint byte_count) {
    if (byte_count <= 0 || byte_count > 256) {
        throw_illegal_state(env, "invalid random length");
        return nullptr;
    }
    std::vector<uint8_t> buf(static_cast<std::size_t>(byte_count));
    if (!pm_crypto::random_bytes(buf.data(), buf.size())) {
        throw_illegal_state(env, "random generation failed");
        return nullptr;
    }
    std::string hex = pm_crypto::bytes_to_hex(buf.data(), buf.size());
    pm_crypto::secure_zero(buf.data(), buf.size());
    jstring result = env->NewStringUTF(hex.c_str());
    pm_crypto::secure_zero(hex.data(), hex.size());
    return result;
}

jstring native_sha256_hex(JNIEnv* env, jobject /*thiz*/, jbyteArray input) {
    if (!input) {
        return env->NewStringUTF("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }
    const jsize len = env->GetArrayLength(input);
    if (len <= 0) {
        return env->NewStringUTF("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }
    jbyte* bytes = env->GetByteArrayElements(input, nullptr);
    if (!bytes) {
        throw_illegal_state(env, "read input bytes failed");
        return nullptr;
    }
    std::string hex = pm_crypto::sha256_hex(reinterpret_cast<const uint8_t*>(bytes), static_cast<std::size_t>(len));
    env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    return env->NewStringUTF(hex.c_str());
}

jstring native_sign_request(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring method,
    jstring encoded_path,
    jstring sorted_encoded_query,
    jstring body_hash_hex,
    jlong ts,
    jstring nonce,
    jstring random_hex) {
    const std::string m = jstring_to_std(env, method);
    const std::string p = jstring_to_std(env, encoded_path);
    const std::string q = jstring_to_std(env, sorted_encoded_query);
    const std::string b = jstring_to_std(env, body_hash_hex);
    const std::string n = jstring_to_std(env, nonce);
    const std::string r = jstring_to_std(env, random_hex);

    std::string sig = pm_crypto::sign_request(m, p, q, b, static_cast<int64_t>(ts), n, r);
    return env->NewStringUTF(sig.c_str());
}

jstring native_encrypt_request(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring random_hex,
    jstring method,
    jstring encoded_path,
    jlong ts,
    jstring nonce,
    jbyteArray plain_utf8) {
    if (!plain_utf8) {
        throw_illegal_state(env, "missing plaintext");
        return nullptr;
    }
    const jsize len = env->GetArrayLength(plain_utf8);
    jbyte* bytes = env->GetByteArrayElements(plain_utf8, nullptr);
    if (!bytes) {
        throw_illegal_state(env, "read plaintext failed");
        return nullptr;
    }
    const std::string r = jstring_to_std(env, random_hex);
    const std::string m = jstring_to_std(env, method);
    const std::string p = jstring_to_std(env, encoded_path);
    const std::string n = jstring_to_std(env, nonce);

    std::string enc = pm_crypto::encrypt_request(
        r,
        m,
        p,
        static_cast<int64_t>(ts),
        n,
        reinterpret_cast<const uint8_t*>(bytes),
        static_cast<std::size_t>(len > 0 ? len : 0));
    env->ReleaseByteArrayElements(plain_utf8, bytes, JNI_ABORT);

    if (enc.empty()) {
        throw_illegal_state(env, "encrypt failed");
        return nullptr;
    }
    return env->NewStringUTF(enc.c_str());
}

jbyteArray native_decrypt_response(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring random_hex,
    jstring enc_data_b64url) {
    const std::string r = jstring_to_std(env, random_hex);
    const std::string e = jstring_to_std(env, enc_data_b64url);
    std::vector<uint8_t> plain;
    if (!pm_crypto::decrypt_response(r, e, plain)) {
        throw_illegal_state(env, "decrypt failed");
        return nullptr;
    }
    jbyteArray out = env->NewByteArray(static_cast<jsize>(plain.size()));
    if (!out) {
        if (!plain.empty()) pm_crypto::secure_zero(plain.data(), plain.size());
        return nullptr;
    }
    if (!plain.empty()) {
        env->SetByteArrayRegion(out, 0, static_cast<jsize>(plain.size()), reinterpret_cast<const jbyte*>(plain.data()));
        pm_crypto::secure_zero(plain.data(), plain.size());
    }
    return out;
}

jstring native_sha256_base64(JNIEnv* env, jobject /*thiz*/, jbyteArray input) {
    if (!input) {
        return env->NewStringUTF("");
    }
    const jsize len = env->GetArrayLength(input);
    if (len <= 0) {
        return env->NewStringUTF("");
    }
    jbyte* bytes = env->GetByteArrayElements(input, nullptr);
    if (!bytes) {
        throw_illegal_state(env, "read input bytes failed");
        return nullptr;
    }
    std::string b64 = pm_crypto::sha256_base64(
        reinterpret_cast<const uint8_t*>(bytes),
        static_cast<std::size_t>(len));
    env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    return env->NewStringUTF(b64.c_str());
}

jstring native_sign_gateway(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring method,
    jstring encoded_path,
    jstring canonical_query,
    jstring body_sha256_b64,
    jstring timestamp,
    jstring nonce,
    jstring as_value,
    jstring secret) {
    const std::string m = jstring_to_std(env, method);
    const std::string p = jstring_to_std(env, encoded_path);
    const std::string q = jstring_to_std(env, canonical_query);
    const std::string b = jstring_to_std(env, body_sha256_b64);
    const std::string t = jstring_to_std(env, timestamp);
    const std::string n = jstring_to_std(env, nonce);
    const std::string a = jstring_to_std(env, as_value);
    const std::string s = jstring_to_std(env, secret);

    std::string sig = pm_crypto::sign_gateway(m, p, q, b, t, n, a, s);
    return env->NewStringUTF(sig.c_str());
}

const JNINativeMethod kMethods[] = {
    {const_cast<char*>("nativeRandomHex"), const_cast<char*>("(I)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_random_hex)},
    {const_cast<char*>("nativeSha256Hex"), const_cast<char*>("([B)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_sha256_hex)},
    {const_cast<char*>("nativeSignRequest"),
     const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;Ljava/lang/String;)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_sign_request)},
    {const_cast<char*>("nativeEncryptRequest"),
     const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;[B)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_encrypt_request)},
    {const_cast<char*>("nativeDecryptResponse"),
     const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;)[B"),
     reinterpret_cast<void*>(native_decrypt_response)},
    {const_cast<char*>("nativeSha256Base64"),
     const_cast<char*>("([B)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_sha256_base64)},
    {const_cast<char*>("nativeSignGateway"),
     const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"),
     reinterpret_cast<void*>(native_sign_gateway)},
};

}  // namespace

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
    jclass bridge = env->FindClass("cn/partialy/pm/network/crypto/NativeCryptoBridge");
    if (!bridge) {
        return JNI_ERR;
    }
    const jint rc = env->RegisterNatives(
        bridge,
        kMethods,
        static_cast<jint>(sizeof(kMethods) / sizeof(kMethods[0])));
    env->DeleteLocalRef(bridge);
    return (rc == JNI_OK) ? JNI_VERSION_1_6 : JNI_ERR;
}
