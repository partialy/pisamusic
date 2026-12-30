#include "sha256.h"

#include <algorithm>
#include <cstring>

namespace pm_crypto {

namespace {

constexpr uint32_t K256[64] = {
    0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
    0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
    0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
    0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
    0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
    0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
    0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
    0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u,
};

inline uint32_t rotr(uint32_t x, uint32_t n) {
    return (x >> n) | (x << (32u - n));
}

inline uint32_t load_be32(const uint8_t* p) {
    return (static_cast<uint32_t>(p[0]) << 24) |
           (static_cast<uint32_t>(p[1]) << 16) |
           (static_cast<uint32_t>(p[2]) << 8) |
           static_cast<uint32_t>(p[3]);
}

inline void store_be32(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>((v >> 24) & 0xffu);
    p[1] = static_cast<uint8_t>((v >> 16) & 0xffu);
    p[2] = static_cast<uint8_t>((v >> 8) & 0xffu);
    p[3] = static_cast<uint8_t>(v & 0xffu);
}

struct Sha256Ctx {
    uint32_t state[8];
    uint64_t bit_len;
    uint8_t buf[64];
    std::size_t buf_len;
};

void sha256_init(Sha256Ctx& ctx) {
    ctx.state[0] = 0x6a09e667u;
    ctx.state[1] = 0xbb67ae85u;
    ctx.state[2] = 0x3c6ef372u;
    ctx.state[3] = 0xa54ff53au;
    ctx.state[4] = 0x510e527fu;
    ctx.state[5] = 0x9b05688cu;
    ctx.state[6] = 0x1f83d9abu;
    ctx.state[7] = 0x5be0cd19u;
    ctx.bit_len = 0;
    ctx.buf_len = 0;
}

void sha256_transform(Sha256Ctx& ctx, const uint8_t block[64]) {
    uint32_t w[64];
    for (int i = 0; i < 16; ++i) {
        w[i] = load_be32(block + i * 4);
    }
    for (int i = 16; i < 64; ++i) {
        const uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
        const uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }

    uint32_t a = ctx.state[0];
    uint32_t b = ctx.state[1];
    uint32_t c = ctx.state[2];
    uint32_t d = ctx.state[3];
    uint32_t e = ctx.state[4];
    uint32_t f = ctx.state[5];
    uint32_t g = ctx.state[6];
    uint32_t h = ctx.state[7];

    for (int i = 0; i < 64; ++i) {
        const uint32_t s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
        const uint32_t ch = (e & f) ^ ((~e) & g);
        const uint32_t temp1 = h + s1 + ch + K256[i] + w[i];
        const uint32_t s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
        const uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        const uint32_t temp2 = s0 + maj;

        h = g;
        g = f;
        f = e;
        e = d + temp1;
        d = c;
        c = b;
        b = a;
        a = temp1 + temp2;
    }

    ctx.state[0] += a;
    ctx.state[1] += b;
    ctx.state[2] += c;
    ctx.state[3] += d;
    ctx.state[4] += e;
    ctx.state[5] += f;
    ctx.state[6] += g;
    ctx.state[7] += h;
    secure_zero(w, sizeof(w));
}

void sha256_update(Sha256Ctx& ctx, const uint8_t* data, std::size_t len) {
    if (len == 0) return;
    ctx.bit_len += static_cast<uint64_t>(len) * 8u;
    std::size_t offset = 0;
    if (ctx.buf_len > 0) {
        const std::size_t take = std::min(64u - ctx.buf_len, len);
        std::memcpy(ctx.buf + ctx.buf_len, data, take);
        ctx.buf_len += take;
        offset += take;
        if (ctx.buf_len == 64) {
            sha256_transform(ctx, ctx.buf);
            ctx.buf_len = 0;
        }
    }
    while (offset + 64 <= len) {
        sha256_transform(ctx, data + offset);
        offset += 64;
    }
    if (offset < len) {
        ctx.buf_len = len - offset;
        std::memcpy(ctx.buf, data + offset, ctx.buf_len);
    }
}

void sha256_final(Sha256Ctx& ctx, uint8_t out[32]) {
    uint8_t pad[64];
    std::memset(pad, 0, sizeof(pad));
    pad[0] = 0x80u;
    const std::size_t pad_len = (ctx.buf_len < 56) ? (56 - ctx.buf_len) : (120 - ctx.buf_len);
    const uint64_t bit_len = ctx.bit_len;
    sha256_update(ctx, pad, pad_len);
    uint8_t len_bytes[8];
    for (int i = 0; i < 8; ++i) {
        len_bytes[i] = static_cast<uint8_t>((bit_len >> (56 - i * 8)) & 0xffu);
    }
    // 注意：此处不叠加长度字段自身的 bit_len。
    std::memcpy(ctx.buf + ctx.buf_len, len_bytes, 8);
    ctx.buf_len += 8;
    sha256_transform(ctx, ctx.buf);

    for (int i = 0; i < 8; ++i) {
        store_be32(out + i * 4, ctx.state[i]);
    }
    secure_zero(&ctx, sizeof(ctx));
}

int hex_nibble(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

}  // namespace

void secure_zero(void* ptr, std::size_t len) {
    if (!ptr || len == 0) return;
    volatile uint8_t* p = static_cast<volatile uint8_t*>(ptr);
    while (len--) {
        *p++ = 0;
    }
}

void sha256(const uint8_t* data, std::size_t len, uint8_t out[32]) {
    Sha256Ctx ctx;
    sha256_init(ctx);
    sha256_update(ctx, data, len);
    sha256_final(ctx, out);
}

void hmac_sha256(
    const uint8_t* key,
    std::size_t key_len,
    const uint8_t* data,
    std::size_t data_len,
    uint8_t out[32]) {
    uint8_t k_block[64];
    std::memset(k_block, 0, sizeof(k_block));
    if (key_len > 64) {
        sha256(key, key_len, k_block);
    } else if (key_len > 0) {
        std::memcpy(k_block, key, key_len);
    }

    uint8_t ipad[64];
    uint8_t opad[64];
    for (int i = 0; i < 64; ++i) {
        ipad[i] = k_block[i] ^ 0x36u;
        opad[i] = k_block[i] ^ 0x5cu;
    }

    uint8_t inner_hash[32];
    Sha256Ctx ictx;
    sha256_init(ictx);
    sha256_update(ictx, ipad, sizeof(ipad));
    sha256_update(ictx, data, data_len);
    sha256_final(ictx, inner_hash);

    Sha256Ctx octx;
    sha256_init(octx);
    sha256_update(octx, opad, sizeof(opad));
    sha256_update(octx, inner_hash, sizeof(inner_hash));
    sha256_final(octx, out);

    secure_zero(k_block, sizeof(k_block));
    secure_zero(ipad, sizeof(ipad));
    secure_zero(opad, sizeof(opad));
    secure_zero(inner_hash, sizeof(inner_hash));
}

std::string bytes_to_hex(const uint8_t* data, std::size_t len) {
    static constexpr char kHex[] = "0123456789abcdef";
    std::string out;
    out.resize(len * 2);
    for (std::size_t i = 0; i < len; ++i) {
        out[i * 2] = kHex[(data[i] >> 4) & 0x0fu];
        out[i * 2 + 1] = kHex[data[i] & 0x0fu];
    }
    return out;
}

bool hex_to_bytes(const std::string& hex, std::vector<uint8_t>& out) {
    if ((hex.size() & 1u) != 0) return false;
    out.clear();
    out.reserve(hex.size() / 2);
    for (std::size_t i = 0; i < hex.size(); i += 2) {
        const int hi = hex_nibble(hex[i]);
        const int lo = hex_nibble(hex[i + 1]);
        if (hi < 0 || lo < 0) {
            out.clear();
            return false;
        }
        out.push_back(static_cast<uint8_t>((hi << 4) | lo));
    }
    return true;
}

std::string sha256_hex(const uint8_t* data, std::size_t len) {
    uint8_t digest[32];
    sha256(data, len, digest);
    std::string hex = bytes_to_hex(digest, sizeof(digest));
    secure_zero(digest, sizeof(digest));
    return hex;
}

bool constant_time_eq(const uint8_t* a, const uint8_t* b, std::size_t len) {
    volatile uint8_t diff = 0;
    for (std::size_t i = 0; i < len; ++i) {
        diff = static_cast<uint8_t>(diff | (a[i] ^ b[i]));
    }
    return diff == 0;
}

}  // namespace pm_crypto
