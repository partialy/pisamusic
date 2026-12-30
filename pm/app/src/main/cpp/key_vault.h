#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace pm_crypto {

void derive_android_master_key(
    const uint8_t pepper[32],
    const std::string& cert_sha256_hex,
    const std::string& package_name,
    uint8_t out[32]);

std::string sign_request_with_key(
    const uint8_t master_key[32],
    const std::string& method,
    const std::string& encoded_path,
    const std::string& sorted_encoded_query,
    const std::string& body_hash_hex,
    int64_t ts,
    const std::string& nonce,
    const std::string& random_hex);

std::string encrypt_request_with_key(
    const uint8_t master_key[32],
    const std::string& random_hex,
    const std::string& method,
    const std::string& encoded_path,
    int64_t ts,
    const std::string& nonce,
    const uint8_t* plain_utf8,
    std::size_t plain_len);

bool decrypt_response_with_key(
    const uint8_t master_key[32],
    const std::string& random_hex,
    const std::string& enc_data_b64url,
    std::vector<uint8_t>& plain_out);

std::string sign_request(
    const std::string& method,
    const std::string& encoded_path,
    const std::string& sorted_encoded_query,
    const std::string& body_hash_hex,
    int64_t ts,
    const std::string& nonce,
    const std::string& random_hex);

std::string encrypt_request(
    const std::string& random_hex,
    const std::string& method,
    const std::string& encoded_path,
    int64_t ts,
    const std::string& nonce,
    const uint8_t* plain_utf8,
    std::size_t plain_len);

bool decrypt_response(
    const std::string& random_hex,
    const std::string& enc_data_b64url,
    std::vector<uint8_t>& plain_out);

std::string sha256_base64(const uint8_t* data, std::size_t len);

std::string sign_gateway(
    const std::string& method,
    const std::string& encoded_path,
    const std::string& canonical_query,
    const std::string& body_sha256_b64,
    const std::string& timestamp,
    const std::string& nonce,
    const std::string& as_value,
    const std::string& secret);

}  // namespace pm_crypto
