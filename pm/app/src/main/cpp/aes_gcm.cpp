#include "aes_gcm.h"
#include "sha256.h"

#include <algorithm>
#include <cstring>
#include <fcntl.h>
#include <unistd.h>

namespace pm_crypto {

namespace {

constexpr uint8_t kSbox[256] = {
    0x63, 0x7c, 0x77, 0x7b, 0xf2, 0x6b, 0x6f, 0xc5, 0x30, 0x01, 0x67, 0x2b, 0xfe, 0xd7, 0xab, 0x76,
    0xca, 0x82, 0xc9, 0x7d, 0xfa, 0x59, 0x47, 0xf0, 0xad, 0xd4, 0xa2, 0xaf, 0x9c, 0xa4, 0x72, 0xc0,
    0xb7, 0xfd, 0x93, 0x26, 0x36, 0x3f, 0xf7, 0xcc, 0x34, 0xa5, 0xe5, 0xf1, 0x71, 0xd8, 0x31, 0x15,
    0x04, 0xc7, 0x23, 0xc3, 0x18, 0x96, 0x05, 0x9a, 0x07, 0x12, 0x80, 0xe2, 0xeb, 0x27, 0xb2, 0x75,
    0x09, 0x83, 0x2c, 0x1a, 0x1b, 0x6e, 0x5a, 0xa0, 0x52, 0x3b, 0xd6, 0xb3, 0x29, 0xe3, 0x2f, 0x84,
    0x53, 0xd1, 0x00, 0xed, 0x20, 0xfc, 0xb1, 0x5b, 0x6a, 0xcb, 0xbe, 0x39, 0x4a, 0x4c, 0x58, 0xcf,
    0xd0, 0xef, 0xaa, 0xfb, 0x43, 0x4d, 0x33, 0x85, 0x45, 0xf9, 0x02, 0x7f, 0x50, 0x3c, 0x9f, 0xa8,
    0x51, 0xa3, 0x40, 0x8f, 0x92, 0x9d, 0x38, 0xf5, 0xbc, 0xb6, 0xda, 0x21, 0x10, 0xff, 0xf3, 0xd2,
    0xcd, 0x0c, 0x13, 0xec, 0x5f, 0x97, 0x44, 0x17, 0xc4, 0xa7, 0x7e, 0x3d, 0x64, 0x5d, 0x19, 0x73,
    0x60, 0x81, 0x4f, 0xdc, 0x22, 0x2a, 0x90, 0x88, 0x46, 0xee, 0xb8, 0x14, 0xde, 0x5e, 0x0b, 0xdb,
    0xe0, 0x32, 0x3a, 0x0a, 0x49, 0x06, 0x24, 0x5c, 0xc2, 0xd3, 0xac, 0x62, 0x91, 0x95, 0xe4, 0x79,
    0xe7, 0xc8, 0x37, 0x6d, 0x8d, 0xd5, 0x4e, 0xa9, 0x6c, 0x56, 0xf4, 0xea, 0x65, 0x7a, 0xae, 0x08,
    0xba, 0x78, 0x25, 0x2e, 0x1c, 0xa6, 0xb4, 0xc6, 0xe8, 0xdd, 0x74, 0x1f, 0x4b, 0xbd, 0x8b, 0x8a,
    0x70, 0x3e, 0xb5, 0x66, 0x48, 0x03, 0xf6, 0x0e, 0x61, 0x35, 0x57, 0xb9, 0x86, 0xc1, 0x1d, 0x9e,
    0xe1, 0xf8, 0x98, 0x11, 0x69, 0xd9, 0x8e, 0x94, 0x9b, 0x1e, 0x87, 0xe9, 0xce, 0x55, 0x28, 0xdf,
    0x8c, 0xa1, 0x89, 0x0d, 0xbf, 0xe6, 0x42, 0x68, 0x41, 0x99, 0x2d, 0x0f, 0xb0, 0x54, 0xbb, 0x16,
};

constexpr uint8_t kRcon[10] = {
    0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1b, 0x36,
};

inline uint8_t xtime(uint8_t x) {
    return static_cast<uint8_t>((x << 1) ^ ((x & 0x80u) ? 0x1bu : 0x00u));
}

void aes128_key_expansion(const uint8_t key[16], uint8_t rk[176]) {
    std::memcpy(rk, key, 16);
    for (int i = 4; i < 44; ++i) {
        uint8_t temp[4];
        std::memcpy(temp, rk + (i - 1) * 4, 4);
        if (i % 4 == 0) {
            const uint8_t t = temp[0];
            temp[0] = static_cast<uint8_t>(kSbox[temp[1]] ^ kRcon[i / 4 - 1]);
            temp[1] = kSbox[temp[2]];
            temp[2] = kSbox[temp[3]];
            temp[3] = kSbox[t];
        }
        for (int j = 0; j < 4; ++j) {
            rk[i * 4 + j] = static_cast<uint8_t>(rk[(i - 4) * 4 + j] ^ temp[j]);
        }
    }
}

void aes128_encrypt_block(const uint8_t rk[176], const uint8_t in[16], uint8_t out[16]) {
    uint8_t s[16];
    for (int i = 0; i < 16; ++i) {
        s[i] = static_cast<uint8_t>(in[i] ^ rk[i]);
    }
    for (int round = 1; round <= 10; ++round) {
        // SubBytes
        for (int i = 0; i < 16; ++i) s[i] = kSbox[s[i]];

        // ShiftRows (column-major state)
        uint8_t t = s[1]; s[1] = s[5]; s[5] = s[9]; s[9] = s[13]; s[13] = t;
        std::swap(s[2], s[10]); std::swap(s[6], s[14]);
        t = s[15]; s[15] = s[11]; s[11] = s[7]; s[7] = s[3]; s[3] = t;

        // MixColumns (skip on final round)
        if (round < 10) {
            for (int c = 0; c < 4; ++c) {
                uint8_t* col = s + c * 4;
                const uint8_t a0 = col[0], a1 = col[1], a2 = col[2], a3 = col[3];
                const uint8_t xr = static_cast<uint8_t>(a0 ^ a1 ^ a2 ^ a3);
                col[0] = static_cast<uint8_t>(a0 ^ xr ^ xtime(static_cast<uint8_t>(a0 ^ a1)));
                col[1] = static_cast<uint8_t>(a1 ^ xr ^ xtime(static_cast<uint8_t>(a1 ^ a2)));
                col[2] = static_cast<uint8_t>(a2 ^ xr ^ xtime(static_cast<uint8_t>(a2 ^ a3)));
                col[3] = static_cast<uint8_t>(a3 ^ xr ^ xtime(static_cast<uint8_t>(a3 ^ a0)));
            }
        }

        // AddRoundKey
        const uint8_t* key = rk + round * 16;
        for (int i = 0; i < 16; ++i) s[i] = static_cast<uint8_t>(s[i] ^ key[i]);
    }
    std::memcpy(out, s, 16);
    secure_zero(s, sizeof(s));
}

inline void store_be64(uint8_t out[8], uint64_t v) {
    for (int i = 0; i < 8; ++i) {
        out[i] = static_cast<uint8_t>((v >> (56 - i * 8)) & 0xffu);
    }
}

inline void inc32(uint8_t ctr[16]) {
    uint32_t c = (static_cast<uint32_t>(ctr[12]) << 24) |
                 (static_cast<uint32_t>(ctr[13]) << 16) |
                 (static_cast<uint32_t>(ctr[14]) << 8) |
                 static_cast<uint32_t>(ctr[15]);
    ++c;
    ctr[12] = static_cast<uint8_t>((c >> 24) & 0xffu);
    ctr[13] = static_cast<uint8_t>((c >> 16) & 0xffu);
    ctr[14] = static_cast<uint8_t>((c >> 8) & 0xffu);
    ctr[15] = static_cast<uint8_t>(c & 0xffu);
}

// GF(2^128) multiplication per NIST SP 800-38D Algorithm 1.
void gf128_mul(const uint8_t x[16], const uint8_t y[16], uint8_t out[16]) {
    uint8_t z[16] = {0};
    uint8_t v[16];
    std::memcpy(v, y, 16);
    for (int i = 0; i < 128; ++i) {
        const uint8_t bit = static_cast<uint8_t>((x[i >> 3] >> (7 - (i & 7))) & 1u);
        if (bit) {
            for (int j = 0; j < 16; ++j) z[j] = static_cast<uint8_t>(z[j] ^ v[j]);
        }
        const uint8_t lsb = static_cast<uint8_t>(v[15] & 1u);
        for (int j = 15; j > 0; --j) {
            v[j] = static_cast<uint8_t>((v[j] >> 1) | ((v[j - 1] & 1u) << 7));
        }
        v[0] = static_cast<uint8_t>(v[0] >> 1);
        if (lsb) {
            v[0] = static_cast<uint8_t>(v[0] ^ 0xe1u);
        }
    }
    std::memcpy(out, z, 16);
}

void ghash_update(const uint8_t h[16], uint8_t y[16], const uint8_t* data, std::size_t len) {
    std::size_t offset = 0;
    while (offset < len) {
        uint8_t block[16] = {0};
        const std::size_t take = std::min<std::size_t>(16, len - offset);
        std::memcpy(block, data + offset, take);
        for (int i = 0; i < 16; ++i) {
            y[i] = static_cast<uint8_t>(y[i] ^ block[i]);
        }
        uint8_t next[16];
        gf128_mul(y, h, next);
        std::memcpy(y, next, 16);
        offset += take;
    }
}

void compute_gcm_tag(
    const uint8_t rk[176],
    const uint8_t h[16],
    const uint8_t j0[16],
    const uint8_t* aad,
    std::size_t aad_len,
    const uint8_t* cipher,
    std::size_t cipher_len,
    uint8_t tag[16]) {
    uint8_t y[16] = {0};
    ghash_update(h, y, aad, aad_len);
    ghash_update(h, y, cipher, cipher_len);
    uint8_t lens[16];
    store_be64(lens, static_cast<uint64_t>(aad_len) * 8u);
    store_be64(lens + 8, static_cast<uint64_t>(cipher_len) * 8u);
    ghash_update(h, y, lens, 16);

    uint8_t s[16];
    aes128_encrypt_block(rk, j0, s);
    for (int i = 0; i < 16; ++i) {
        tag[i] = static_cast<uint8_t>(y[i] ^ s[i]);
    }
    secure_zero(s, sizeof(s));
    secure_zero(y, sizeof(y));
}

void gctr(
    const uint8_t rk[176],
    const uint8_t icb[16],
    const uint8_t* in,
    std::size_t len,
    uint8_t* out) {
    uint8_t ctr[16];
    std::memcpy(ctr, icb, 16);
    std::size_t offset = 0;
    uint8_t stream[16];
    while (offset < len) {
        aes128_encrypt_block(rk, ctr, stream);
        const std::size_t take = std::min<std::size_t>(16, len - offset);
        for (std::size_t i = 0; i < take; ++i) {
            out[offset + i] = static_cast<uint8_t>(in[offset + i] ^ stream[i]);
        }
        inc32(ctr);
        offset += take;
    }
    secure_zero(stream, sizeof(stream));
    secure_zero(ctr, sizeof(ctr));
}

int b64url_value(char c) {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '-') return 62;
    if (c == '_') return 63;
    return -1;
}

}  // namespace

bool random_bytes(uint8_t* out, std::size_t len) {
    if (!out || len == 0) return len == 0;
    const int fd = ::open("/dev/urandom", O_RDONLY);
    if (fd < 0) return false;
    std::size_t done = 0;
    while (done < len) {
        const ssize_t n = ::read(fd, out + done, len - done);
        if (n <= 0) {
            ::close(fd);
            secure_zero(out, len);
            return false;
        }
        done += static_cast<std::size_t>(n);
    }
    ::close(fd);
    return true;
}

void aes_128_gcm_encrypt(
    const uint8_t key[16],
    const uint8_t iv[12],
    const uint8_t* aad,
    std::size_t aad_len,
    const uint8_t* plain,
    std::size_t plain_len,
    std::vector<uint8_t>& cipher_out,
    uint8_t tag_out[16]) {
    uint8_t rk[176];
    aes128_key_expansion(key, rk);

    uint8_t zero[16] = {0};
    uint8_t h[16];
    aes128_encrypt_block(rk, zero, h);

    uint8_t j0[16] = {0};
    std::memcpy(j0, iv, 12);
    j0[15] = 0x01u;

    uint8_t ctr[16];
    std::memcpy(ctr, j0, 16);
    inc32(ctr);

    cipher_out.resize(plain_len);
    if (plain_len > 0) {
        gctr(rk, ctr, plain, plain_len, cipher_out.data());
    }
    compute_gcm_tag(
        rk,
        h,
        j0,
        aad,
        aad_len,
        plain_len > 0 ? cipher_out.data() : nullptr,
        plain_len,
        tag_out);

    secure_zero(rk, sizeof(rk));
    secure_zero(h, sizeof(h));
    secure_zero(j0, sizeof(j0));
    secure_zero(ctr, sizeof(ctr));
}

bool aes_128_gcm_decrypt(
    const uint8_t key[16],
    const uint8_t iv[12],
    const uint8_t* aad,
    std::size_t aad_len,
    const uint8_t* cipher,
    std::size_t cipher_len,
    const uint8_t tag[16],
    std::vector<uint8_t>& plain_out) {
    uint8_t rk[176];
    aes128_key_expansion(key, rk);

    uint8_t zero[16] = {0};
    uint8_t h[16];
    aes128_encrypt_block(rk, zero, h);

    uint8_t j0[16] = {0};
    std::memcpy(j0, iv, 12);
    j0[15] = 0x01u;

    uint8_t expected_tag[16];
    compute_gcm_tag(rk, h, j0, aad, aad_len, cipher, cipher_len, expected_tag);
    if (!constant_time_eq(expected_tag, tag, 16)) {
        secure_zero(expected_tag, sizeof(expected_tag));
        secure_zero(rk, sizeof(rk));
        secure_zero(h, sizeof(h));
        secure_zero(j0, sizeof(j0));
        plain_out.clear();
        return false;
    }

    uint8_t ctr[16];
    std::memcpy(ctr, j0, 16);
    inc32(ctr);

    plain_out.resize(cipher_len);
    if (cipher_len > 0) {
        gctr(rk, ctr, cipher, cipher_len, plain_out.data());
    }

    secure_zero(expected_tag, sizeof(expected_tag));
    secure_zero(rk, sizeof(rk));
    secure_zero(h, sizeof(h));
    secure_zero(j0, sizeof(j0));
    secure_zero(ctr, sizeof(ctr));
    return true;
}

std::string base64_encode(const uint8_t* data, std::size_t len) {
    static constexpr char kAlphabet[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve(((len + 2) / 3) * 4);
    std::size_t i = 0;
    while (i + 3 <= len) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8) |
                           static_cast<uint32_t>(data[i + 2]);
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 6) & 0x3fu]);
        out.push_back(kAlphabet[v & 0x3fu]);
        i += 3;
    }
    if (i + 1 == len) {
        const uint32_t v = static_cast<uint32_t>(data[i]) << 16;
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
        out.push_back('=');
        out.push_back('=');
    } else if (i + 2 == len) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8);
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 6) & 0x3fu]);
        out.push_back('=');
    }
    return out;
}

std::string base64url_encode(const uint8_t* data, std::size_t len) {
    static constexpr char kAlphabet[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    std::string out;
    out.reserve(((len + 2) / 3) * 4);
    std::size_t i = 0;
    while (i + 3 <= len) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8) |
                           static_cast<uint32_t>(data[i + 2]);
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 6) & 0x3fu]);
        out.push_back(kAlphabet[v & 0x3fu]);
        i += 3;
    }
    if (i + 1 == len) {
        const uint32_t v = static_cast<uint32_t>(data[i]) << 16;
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
    } else if (i + 2 == len) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8);
        out.push_back(kAlphabet[(v >> 18) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 12) & 0x3fu]);
        out.push_back(kAlphabet[(v >> 6) & 0x3fu]);
    }
    return out;
}

bool base64url_decode(const std::string& input, std::vector<uint8_t>& out) {
    out.clear();
    std::size_t len = input.size();
    while (len > 0 && input[len - 1] == '=') --len;
    if (len % 4 == 1) return false;
    out.reserve((len * 3) / 4);

    std::size_t i = 0;
    while (i + 4 <= len) {
        const int a = b64url_value(input[i]);
        const int b = b64url_value(input[i + 1]);
        const int c = b64url_value(input[i + 2]);
        const int d = b64url_value(input[i + 3]);
        if (a < 0 || b < 0 || c < 0 || d < 0) {
            out.clear();
            return false;
        }
        const uint32_t v = (static_cast<uint32_t>(a) << 18) |
                           (static_cast<uint32_t>(b) << 12) |
                           (static_cast<uint32_t>(c) << 6) |
                           static_cast<uint32_t>(d);
        out.push_back(static_cast<uint8_t>((v >> 16) & 0xffu));
        out.push_back(static_cast<uint8_t>((v >> 8) & 0xffu));
        out.push_back(static_cast<uint8_t>(v & 0xffu));
        i += 4;
    }
    const std::size_t rem = len - i;
    if (rem == 2) {
        const int a = b64url_value(input[i]);
        const int b = b64url_value(input[i + 1]);
        if (a < 0 || b < 0) {
            out.clear();
            return false;
        }
        const uint32_t v = (static_cast<uint32_t>(a) << 18) |
                           (static_cast<uint32_t>(b) << 12);
        out.push_back(static_cast<uint8_t>((v >> 16) & 0xffu));
    } else if (rem == 3) {
        const int a = b64url_value(input[i]);
        const int b = b64url_value(input[i + 1]);
        const int c = b64url_value(input[i + 2]);
        if (a < 0 || b < 0 || c < 0) {
            out.clear();
            return false;
        }
        const uint32_t v = (static_cast<uint32_t>(a) << 18) |
                           (static_cast<uint32_t>(b) << 12) |
                           (static_cast<uint32_t>(c) << 6);
        out.push_back(static_cast<uint8_t>((v >> 16) & 0xffu));
        out.push_back(static_cast<uint8_t>((v >> 8) & 0xffu));
    }
    return true;
}

}  // namespace pm_crypto
