#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace pm_crypto {

void secure_zero(void* ptr, std::size_t len);

void sha256(const uint8_t* data, std::size_t len, uint8_t out[32]);

void hmac_sha256(
    const uint8_t* key,
    std::size_t key_len,
    const uint8_t* data,
    std::size_t data_len,
    uint8_t out[32]);

std::string bytes_to_hex(const uint8_t* data, std::size_t len);

bool hex_to_bytes(const std::string& hex, std::vector<uint8_t>& out);

std::string sha256_hex(const uint8_t* data, std::size_t len);

bool constant_time_eq(const uint8_t* a, const uint8_t* b, std::size_t len);

}  // namespace pm_crypto
