#include "key_vault.h"
#include "aes_gcm.h"
#include "apk_cert.h"
#include "generated_pepper.h"
#include "sha256.h"

#include <algorithm>
#include <cctype>
#include <cstring>
#include <mutex>
#include <utility>

namespace pm_crypto {

namespace {

inline uint8_t rotr8(uint8_t v, unsigned n) {
    return static_cast<uint8_t>((v >> n) | (v << (8u - n)));
}

void decode_xor_bytes(const uint8_t* encoded, std::size_t len, std::string& out) {
    out.resize(len);
    const volatile uint8_t* src = encoded;
    volatile uint8_t key = kStrXorKey;
    for (std::size_t i = 0; i < len; ++i) {
        out[i] = static_cast<char>(src[i] ^ key ^ static_cast<uint8_t>(i * 17u));
    }
}

bool is_blank_ascii(const std::string& s) {
    for (char c : s) {
        if (c != ' ' && c != '\t' && c != '\r' && c != '\n') return false;
    }
    return true;
}

void reconstruct_pepper(uint8_t out[32]) {
    for (std::size_t i = 0; i < 32; ++i) {
        const std::size_t slot = kPepperPerm[i];
        const uint8_t masked = (slot < 16) ? kPepperPartA[slot] : kPepperPartB[slot - 16];
        const uint8_t unxored = static_cast<uint8_t>(masked ^ kPepperXor[i]);
        out[i] = rotr8(unxored, static_cast<unsigned>(kPepperRot[i]));
    }
}

void derive_sub_key(
    const uint8_t master_key[32],
    const char* label,
    const std::string& random_hex,
    uint8_t out[32]) {
    std::string input;
    input.reserve(std::strlen(label) + 1 + random_hex.size());
    input.append(label);
    input.push_back('|');
    input.append(random_hex);
    hmac_sha256(
        master_key,
        32,
        reinterpret_cast<const uint8_t*>(input.data()),
        input.size(),
        out);
    secure_zero(input.data(), input.size());
}

std::string to_upper_ascii(const std::string& s) {
    std::string out = s;
    for (char& c : out) {
        if (c >= 'a' && c <= 'z') c = static_cast<char>(c - 'a' + 'A');
    }
    return out;
}

template <typename Fn>
auto with_master_key(Fn&& fn) -> decltype(fn(std::declval<const uint8_t*>())) {
    static std::once_flag once;
    static uint8_t masked_key[32];
    static uint8_t runtime_mask[32];
    std::call_once(once, []() {
        uint8_t pepper[32];
        reconstruct_pepper(pepper);
        const AppIdentity id = read_current_app_identity();
        uint8_t raw_key[32];
        derive_android_master_key(pepper, id.cert_sha256_hex, id.package_name, raw_key);
        secure_zero(pepper, sizeof(pepper));

        if (!random_bytes(runtime_mask, sizeof(runtime_mask))) {
            for (std::size_t i = 0; i < 32; ++i) runtime_mask[i] = static_cast<uint8_t>(0xa5u ^ (i * 13u));
        }
        for (std::size_t i = 0; i < 32; ++i) {
            masked_key[i] = static_cast<uint8_t>(raw_key[i] ^ runtime_mask[i]);
        }
        secure_zero(raw_key, sizeof(raw_key));
    });

    uint8_t key[32];
    for (std::size_t i = 0; i < 32; ++i) {
        key[i] = static_cast<uint8_t>(masked_key[i] ^ runtime_mask[i]);
    }
    auto result = fn(key);
    secure_zero(key, sizeof(key));
    return result;
}

}  // namespace

void derive_android_master_key(
    const uint8_t pepper[32],
    const std::string& cert_sha256_hex,
    const std::string& package_name,
    uint8_t out[32]) {
    std::string data;
    data.reserve(cert_sha256_hex.size() + package_name.size() + 16);
    data.append(cert_sha256_hex);
    data.push_back('|');
    data.append(package_name);
    data.append("|android|v2");
    hmac_sha256(
        pepper,
        32,
        reinterpret_cast<const uint8_t*>(data.data()),
        data.size(),
        out);
    secure_zero(data.data(), data.size());
}

std::string sign_request_with_key(
    const uint8_t master_key[32],
    const std::string& method,
    const std::string& encoded_path,
    const std::string& sorted_encoded_query,
    const std::string& body_hash_hex,
    int64_t ts,
    const std::string& nonce,
    const std::string& random_hex) {
    uint8_t sign_key[32];
    derive_sub_key(master_key, "sign", random_hex, sign_key);

    std::string canonical;
    canonical.reserve(method.size() + encoded_path.size() + sorted_encoded_query.size() + body_hash_hex.size() + nonce.size() + 48);
    canonical.append(to_upper_ascii(method));
    canonical.push_back('\n');
    canonical.append(encoded_path);
    canonical.push_back('\n');
    canonical.append(sorted_encoded_query);
    canonical.push_back('\n');
    canonical.append(body_hash_hex);
    canonical.push_back('\n');
    canonical.append(std::to_string(ts));
    canonical.push_back('\n');
    canonical.append(nonce);
    canonical.append("\nandroid");

    uint8_t mac[32];
    hmac_sha256(
        sign_key,
        sizeof(sign_key),
        reinterpret_cast<const uint8_t*>(canonical.data()),
        canonical.size(),
        mac);
    std::string hex = bytes_to_hex(mac, sizeof(mac));
    secure_zero(sign_key, sizeof(sign_key));
    secure_zero(mac, sizeof(mac));
    secure_zero(canonical.data(), canonical.size());
    return hex;
}

std::string encrypt_request_with_key(
    const uint8_t master_key[32],
    const std::string& random_hex,
    const std::string& method,
    const std::string& encoded_path,
    int64_t ts,
    const std::string& nonce,
    const uint8_t* plain_utf8,
    std::size_t plain_len) {
    uint8_t enc_key_full[32];
    derive_sub_key(master_key, "enc", random_hex, enc_key_full);

    uint8_t iv[12];
    if (!random_bytes(iv, sizeof(iv))) {
        secure_zero(enc_key_full, sizeof(enc_key_full));
        return "";
    }

    std::string aad;
    aad.reserve(method.size() + encoded_path.size() + nonce.size() + 48);
    aad.append("req|");
    aad.append(to_upper_ascii(method));
    aad.push_back('|');
    aad.append(encoded_path);
    aad.push_back('|');
    aad.append(std::to_string(ts));
    aad.push_back('|');
    aad.append(nonce);
    aad.append("|android");

    std::vector<uint8_t> cipher;
    uint8_t tag[16];
    aes_128_gcm_encrypt(
        enc_key_full,
        iv,
        reinterpret_cast<const uint8_t*>(aad.data()),
        aad.size(),
        plain_utf8,
        plain_len,
        cipher,
        tag);

    std::vector<uint8_t> combined;
    combined.reserve(sizeof(iv) + cipher.size() + sizeof(tag));
    combined.insert(combined.end(), iv, iv + sizeof(iv));
    combined.insert(combined.end(), cipher.begin(), cipher.end());
    combined.insert(combined.end(), tag, tag + sizeof(tag));

    std::string b64 = base64url_encode(combined.data(), combined.size());

    secure_zero(enc_key_full, sizeof(enc_key_full));
    secure_zero(iv, sizeof(iv));
    secure_zero(tag, sizeof(tag));
    if (!cipher.empty()) secure_zero(cipher.data(), cipher.size());
    secure_zero(combined.data(), combined.size());
    return b64;
}

bool decrypt_response_with_key(
    const uint8_t master_key[32],
    const std::string& random_hex,
    const std::string& enc_data_b64url,
    std::vector<uint8_t>& plain_out) {
    std::vector<uint8_t> raw;
    if (!base64url_decode(enc_data_b64url, raw) || raw.size() < 28) {
        return false;
    }

    uint8_t enc_key_full[32];
    derive_sub_key(master_key, "enc", random_hex, enc_key_full);

    std::string aad = "resp|" + random_hex + "|android";
    const uint8_t* iv = raw.data();
    const uint8_t* cipher = raw.data() + 12;
    const std::size_t cipher_len = raw.size() - 28;
    const uint8_t* tag = raw.data() + raw.size() - 16;

    const bool ok = aes_128_gcm_decrypt(
        enc_key_full,
        iv,
        reinterpret_cast<const uint8_t*>(aad.data()),
        aad.size(),
        cipher,
        cipher_len,
        tag,
        plain_out);

    secure_zero(enc_key_full, sizeof(enc_key_full));
    return ok;
}

std::string sign_request(
    const std::string& method,
    const std::string& encoded_path,
    const std::string& sorted_encoded_query,
    const std::string& body_hash_hex,
    int64_t ts,
    const std::string& nonce,
    const std::string& random_hex) {
    return with_master_key([&](const uint8_t* key) {
        return sign_request_with_key(key, method, encoded_path, sorted_encoded_query, body_hash_hex, ts, nonce, random_hex);
    });
}

std::string encrypt_request(
    const std::string& random_hex,
    const std::string& method,
    const std::string& encoded_path,
    int64_t ts,
    const std::string& nonce,
    const uint8_t* plain_utf8,
    std::size_t plain_len) {
    return with_master_key([&](const uint8_t* key) {
        return encrypt_request_with_key(key, random_hex, method, encoded_path, ts, nonce, plain_utf8, plain_len);
    });
}

bool decrypt_response(
    const std::string& random_hex,
    const std::string& enc_data_b64url,
    std::vector<uint8_t>& plain_out) {
    return with_master_key([&](const uint8_t* key) {
        return decrypt_response_with_key(key, random_hex, enc_data_b64url, plain_out);
    });
}

std::string sha256_base64(const uint8_t* data, std::size_t len) {
    if (!data || len == 0) return "";
    uint8_t digest[32];
    sha256(data, len, digest);
    std::string out = base64_encode(digest, sizeof(digest));
    secure_zero(digest, sizeof(digest));
    return out;
}

std::string sign_gateway(
    const std::string& method,
    const std::string& encoded_path,
    const std::string& canonical_query,
    const std::string& body_sha256_b64,
    const std::string& timestamp,
    const std::string& nonce,
    const std::string& as_value,
    const std::string& secret) {
    std::string fallback_secret;
    std::string fallback_as;
    const std::string& eff_secret = is_blank_ascii(secret)
        ? (decode_xor_bytes(kDefaultGwSecretEnc, sizeof(kDefaultGwSecretEnc), fallback_secret), fallback_secret)
        : secret;
    const std::string& eff_as = is_blank_ascii(as_value)
        ? (decode_xor_bytes(kDefaultGwAsEnc, sizeof(kDefaultGwAsEnc), fallback_as), fallback_as)
        : as_value;

    std::string canonical;
    canonical.reserve(method.size() + encoded_path.size() + canonical_query.size() + body_sha256_b64.size() + timestamp.size() + nonce.size() + eff_as.size() + 16);
    canonical.append("v2\n");
    canonical.append(to_upper_ascii(method));
    canonical.push_back('\n');
    canonical.append(encoded_path);
    canonical.push_back('\n');
    canonical.append(canonical_query);
    canonical.push_back('\n');
    canonical.append(body_sha256_b64);
    canonical.push_back('\n');
    canonical.append(timestamp);
    canonical.push_back('\n');
    canonical.append(nonce);
    canonical.push_back('\n');
    canonical.append(eff_as);

    uint8_t mac[32];
    hmac_sha256(
        reinterpret_cast<const uint8_t*>(eff_secret.data()),
        eff_secret.size(),
        reinterpret_cast<const uint8_t*>(canonical.data()),
        canonical.size(),
        mac);
    std::string out = base64_encode(mac, sizeof(mac));
    secure_zero(mac, sizeof(mac));
    secure_zero(canonical.data(), canonical.size());
    if (!fallback_secret.empty()) secure_zero(fallback_secret.data(), fallback_secret.size());
    if (!fallback_as.empty()) secure_zero(fallback_as.data(), fallback_as.size());
    return out;
}

}  // namespace pm_crypto
