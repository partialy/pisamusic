#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace pm_crypto {

bool random_bytes(uint8_t* out, std::size_t len);

void aes_128_gcm_encrypt(
    const uint8_t key[16],
    const uint8_t iv[12],
    const uint8_t* aad,
    std::size_t aad_len,
    const uint8_t* plain,
    std::size_t plain_len,
    std::vector<uint8_t>& cipher_out,
    uint8_t tag_out[16]);

bool aes_128_gcm_decrypt(
    const uint8_t key[16],
    const uint8_t iv[12],
    const uint8_t* aad,
    std::size_t aad_len,
    const uint8_t* cipher,
    std::size_t cipher_len,
    const uint8_t tag[16],
    std::vector<uint8_t>& plain_out);

std::string base64_encode(const uint8_t* data, std::size_t len);

std::string base64url_encode(const uint8_t* data, std::size_t len);

bool base64url_decode(const std::string& input, std::vector<uint8_t>& out);

}  // namespace pm_crypto
