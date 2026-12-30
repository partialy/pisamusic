#include "apk_cert.h"
#include "sha256.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <mutex>
#include <sstream>
#include <unistd.h>
#include <vector>

#ifdef __ANDROID__
#include <zlib.h>
#endif

namespace pm_crypto {

namespace {

constexpr uint32_t kZipEocdSig = 0x06054b50u;
constexpr uint32_t kZipCdSig = 0x02014b50u;
constexpr uint32_t kZipLocalSig = 0x04034b50u;
constexpr uint32_t kApkSigV2BlockId = 0x7109871au;
constexpr uint32_t kApkSigV3BlockId = 0xf05368c0u;
constexpr char kApkSigBlockMagic[16] = {
    'A', 'P', 'K', ' ', 'S', 'i', 'g', ' ', 'B', 'l', 'o', 'c', 'k', ' ', '4', '2'
};

uint16_t read_le16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

uint32_t read_le32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

uint64_t read_le64(const uint8_t* p) {
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) {
        v |= static_cast<uint64_t>(p[i]) << (i * 8);
    }
    return v;
}

bool read_file_slice(std::ifstream& ifs, uint64_t offset, std::size_t size, std::vector<uint8_t>& out) {
    out.resize(size);
    ifs.clear();
    ifs.seekg(static_cast<std::streamoff>(offset), std::ios::beg);
    if (!ifs) return false;
    ifs.read(reinterpret_cast<char*>(out.data()), static_cast<std::streamsize>(size));
    return ifs.gcount() == static_cast<std::streamsize>(size);
}

bool read_u32_length_prefixed(
    const uint8_t* buf,
    std::size_t buf_len,
    std::size_t& pos,
    const uint8_t*& slice_out,
    std::size_t& slice_len_out) {
    if (pos + 4 > buf_len) return false;
    const uint32_t len = read_le32(buf + pos);
    pos += 4;
    if (len > buf_len - pos) return false;
    slice_out = buf + pos;
    slice_len_out = len;
    pos += len;
    return true;
}

// 解析 APK Signature Scheme v2/v3 block 中的第一张 X.509 证书 DER 字节。
bool extract_cert_from_v2v3_value(const uint8_t* value, std::size_t value_len, std::string& out_hex) {
    std::size_t pos = 0;
    const uint8_t* signers = nullptr;
    std::size_t signers_len = 0;
    if (!read_u32_length_prefixed(value, value_len, pos, signers, signers_len)) return false;

    std::size_t s_pos = 0;
    const uint8_t* signer = nullptr;
    std::size_t signer_len = 0;
    if (!read_u32_length_prefixed(signers, signers_len, s_pos, signer, signer_len)) return false;

    std::size_t r_pos = 0;
    const uint8_t* signed_data = nullptr;
    std::size_t signed_data_len = 0;
    if (!read_u32_length_prefixed(signer, signer_len, r_pos, signed_data, signed_data_len)) return false;

    std::size_t d_pos = 0;
    const uint8_t* digests = nullptr;
    std::size_t digests_len = 0;
    if (!read_u32_length_prefixed(signed_data, signed_data_len, d_pos, digests, digests_len)) return false;

    const uint8_t* certs = nullptr;
    std::size_t certs_len = 0;
    if (!read_u32_length_prefixed(signed_data, signed_data_len, d_pos, certs, certs_len)) return false;

    std::size_t c_pos = 0;
    const uint8_t* first_cert = nullptr;
    std::size_t first_cert_len = 0;
    if (!read_u32_length_prefixed(certs, certs_len, c_pos, first_cert, first_cert_len)) return false;
    if (first_cert_len == 0) return false;

    out_hex = sha256_hex(first_cert, first_cert_len);
    return true;
}

bool find_eocd(std::ifstream& ifs, uint64_t file_size, uint32_t& cd_offset, uint32_t& cd_size) {
    if (file_size < 22) return false;
    const std::size_t tail_len = static_cast<std::size_t>(std::min<uint64_t>(file_size, 65535u + 22u));
    std::vector<uint8_t> tail;
    if (!read_file_slice(ifs, file_size - tail_len, tail_len, tail)) return false;

    for (std::size_t i = tail_len - 22; ; --i) {
        if (read_le32(tail.data() + i) == kZipEocdSig) {
            const uint16_t comment_len = read_le16(tail.data() + i + 20);
            if (i + 22 + comment_len == tail_len) {
                cd_size = read_le32(tail.data() + i + 12);
                cd_offset = read_le32(tail.data() + i + 16);
                return true;
            }
        }
        if (i == 0) break;
    }
    return false;
}

// 极简 ASN.1 DER 读取：返回 TLV 的 content 起始、长度以及整体结束位置。
bool der_read_tlv(
    const uint8_t* buf,
    std::size_t len,
    std::size_t pos,
    uint8_t& tag_out,
    std::size_t& content_start,
    std::size_t& content_len,
    std::size_t& next_pos) {
    if (pos + 2 > len) return false;
    tag_out = buf[pos++];
    uint8_t l = buf[pos++];
    if ((l & 0x80u) == 0) {
        content_len = l;
    } else {
        const std::size_t n_bytes = l & 0x7fu;
        if (n_bytes == 0 || n_bytes > 4 || pos + n_bytes > len) return false;
        content_len = 0;
        for (std::size_t i = 0; i < n_bytes; ++i) {
            content_len = (content_len << 8) | buf[pos++];
        }
    }
    if (content_len > len - pos) return false;
    content_start = pos;
    next_pos = pos + content_len;
    return true;
}

// 从 PKCS#7 SignedData 提取第一张 X.509 证书 DER。
bool extract_cert_from_pkcs7(const uint8_t* buf, std::size_t len, std::string& out_hex) {
    uint8_t tag = 0;
    std::size_t cs = 0, cl = 0, np = 0;
    // ContentInfo SEQUENCE
    if (!der_read_tlv(buf, len, 0, tag, cs, cl, np) || tag != 0x30u) return false;
    const std::size_t ci_end = np;
    // contentType OID
    if (!der_read_tlv(buf, ci_end, cs, tag, cs, cl, np) || tag != 0x06u) return false;
    // [0] EXPLICIT SignedData
    if (!der_read_tlv(buf, ci_end, np, tag, cs, cl, np) || tag != 0xa0u) return false;
    const std::size_t sd_wrap_end = np;
    // SignedData SEQUENCE
    if (!der_read_tlv(buf, sd_wrap_end, cs, tag, cs, cl, np) || tag != 0x30u) return false;
    const std::size_t sd_end = np;
    std::size_t p = cs;
    // Skip version, digestAlgorithms, encapContentInfo
    for (int i = 0; i < 3; ++i) {
        if (!der_read_tlv(buf, sd_end, p, tag, cs, cl, np)) return false;
        p = np;
    }
    // Look for [0] IMPLICIT certificates
    if (!der_read_tlv(buf, sd_end, p, tag, cs, cl, np) || tag != 0xa0u) return false;
    const std::size_t certs_end = np;
    std::size_t cert_cs = 0, cert_cl = 0, cert_np = 0;
    if (!der_read_tlv(buf, certs_end, cs, tag, cert_cs, cert_cl, cert_np) || tag != 0x30u) return false;
    out_hex = sha256_hex(buf + cs, cert_np - cs);
    return true;
}

bool ends_with_ci(const std::string& s, const char* suffix) {
    const std::size_t slen = std::strlen(suffix);
    if (s.size() < slen) return false;
    for (std::size_t i = 0; i < slen; ++i) {
        char a = s[s.size() - slen + i];
        char b = suffix[i];
        if (a >= 'A' && a <= 'Z') a = static_cast<char>(a - 'A' + 'a');
        if (b >= 'A' && b <= 'Z') b = static_cast<char>(b - 'A' + 'a');
        if (a != b) return false;
    }
    return true;
}

bool extract_cert_from_v1_cd(
    std::ifstream& ifs,
    uint32_t cd_offset,
    uint32_t cd_size,
    std::string& out_hex) {
    std::vector<uint8_t> cd;
    if (!read_file_slice(ifs, cd_offset, cd_size, cd)) return false;
    std::size_t pos = 0;
    while (pos + 46 <= cd.size()) {
        if (read_le32(cd.data() + pos) != kZipCdSig) break;
        const uint16_t method = read_le16(cd.data() + pos + 10);
        const uint32_t comp_size = read_le32(cd.data() + pos + 20);
        const uint32_t uncomp_size = read_le32(cd.data() + pos + 24);
        const uint16_t name_len = read_le16(cd.data() + pos + 28);
        const uint16_t extra_len = read_le16(cd.data() + pos + 30);
        const uint16_t comment_len = read_le16(cd.data() + pos + 32);
        const uint32_t local_offset = read_le32(cd.data() + pos + 42);
        if (pos + 46 + name_len + extra_len + comment_len > cd.size()) break;

        const std::string name(reinterpret_cast<const char*>(cd.data() + pos + 46), name_len);
        pos += 46 + name_len + extra_len + comment_len;

        if (name.rfind("META-INF/", 0) != 0) continue;
        if (!(ends_with_ci(name, ".rsa") || ends_with_ci(name, ".ec") || ends_with_ci(name, ".dsa"))) {
            continue;
        }
        std::vector<uint8_t> lh;
        if (!read_file_slice(ifs, local_offset, 30, lh)) continue;
        if (read_le32(lh.data()) != kZipLocalSig) continue;
        const uint16_t l_name_len = read_le16(lh.data() + 26);
        const uint16_t l_extra_len = read_le16(lh.data() + 28);
        const uint64_t data_offset = static_cast<uint64_t>(local_offset) + 30u + l_name_len + l_extra_len;

        if (comp_size == 0 || comp_size > 1024u * 1024u || uncomp_size > 1024u * 1024u) continue;
        std::vector<uint8_t> raw;
        if (!read_file_slice(ifs, data_offset, comp_size, raw)) continue;

        if (method == 0) {
            if (extract_cert_from_pkcs7(raw.data(), raw.size(), out_hex)) return true;
        }
#ifdef __ANDROID__
        else if (method == 8) {
            std::vector<uint8_t> inflated(uncomp_size);
            z_stream zs{};
            if (inflateInit2(&zs, -MAX_WBITS) == Z_OK) {
                zs.next_in = raw.data();
                zs.avail_in = static_cast<uInt>(raw.size());
                zs.next_out = inflated.data();
                zs.avail_out = static_cast<uInt>(inflated.size());
                const int rc = inflate(&zs, Z_FINISH);
                inflateEnd(&zs);
                if (rc == Z_STREAM_END &&
                    extract_cert_from_pkcs7(inflated.data(), zs.total_out, out_hex)) {
                    return true;
                }
            }
        }
#endif
    }
    return false;
}

std::string read_package_name() {
    std::ifstream ifs("/proc/self/cmdline", std::ios::binary);
    if (!ifs) return "";
    std::string raw;
    std::getline(ifs, raw, '\0');
    const std::size_t colon = raw.find(':');
    if (colon != std::string::npos) {
        raw.resize(colon);
    }
    return raw;
}

std::string find_apk_path(const std::string& package_name) {
    std::string fallback;
    std::ifstream maps("/proc/self/maps");
    if (maps) {
        std::string line;
        while (std::getline(maps, line)) {
            const std::size_t pos = line.find('/');
            if (pos == std::string::npos) continue;
            std::string path = line.substr(pos);
            while (!path.empty() && (path.back() == '\r' || path.back() == '\n' || path.back() == ' ')) {
                path.pop_back();
            }
            if (path.size() < 4 || path.compare(path.size() - 4, 4, ".apk") != 0) continue;
            if (!package_name.empty() && path.find(package_name) != std::string::npos) {
                if (path.find("base.apk") != std::string::npos) return path;
                if (fallback.empty()) fallback = path;
            }
        }
    }
    if (!fallback.empty()) return fallback;

    DIR* dir = ::opendir("/proc/self/fd");
    if (dir) {
        struct dirent* ent = nullptr;
        char target[1024];
        while ((ent = ::readdir(dir)) != nullptr) {
            if (ent->d_name[0] == '.') continue;
            std::string link = std::string("/proc/self/fd/") + ent->d_name;
            const ssize_t n = ::readlink(link.c_str(), target, sizeof(target) - 1);
            if (n <= 0) continue;
            target[n] = '\0';
            std::string path(target);
            if (path.size() < 4 || path.compare(path.size() - 4, 4, ".apk") != 0) continue;
            if (!package_name.empty() && path.find(package_name) != std::string::npos) {
                if (path.find("base.apk") != std::string::npos) {
                    ::closedir(dir);
                    return path;
                }
                if (fallback.empty()) fallback = path;
            }
        }
        ::closedir(dir);
    }
    return fallback;
}

}  // namespace

std::string extract_apk_cert_sha256_from_file(const std::string& apk_path) {
    if (apk_path.empty()) return "";
    std::ifstream ifs(apk_path, std::ios::binary | std::ios::ate);
    if (!ifs) return "";
    const std::streamoff end_pos = ifs.tellg();
    if (end_pos <= 0) return "";
    const uint64_t file_size = static_cast<uint64_t>(end_pos);

    uint32_t cd_offset = 0;
    uint32_t cd_size = 0;
    if (!find_eocd(ifs, file_size, cd_offset, cd_size)) return "";

    // 优先解析 APK Signature Scheme v2 / v3 签名块。
    if (cd_offset >= 32 && cd_offset <= file_size) {
        std::vector<uint8_t> footer;
        if (read_file_slice(ifs, cd_offset - 24, 24, footer) &&
            std::memcmp(footer.data() + 8, kApkSigBlockMagic, sizeof(kApkSigBlockMagic)) == 0) {
            const uint64_t block_size_footer = read_le64(footer.data());
            if (block_size_footer >= 24 && block_size_footer <= cd_offset - 8 &&
                block_size_footer <= 64u * 1024u * 1024u) {
                const uint64_t block_start = cd_offset - 8 - block_size_footer;
                std::vector<uint8_t> block;
                if (read_file_slice(ifs, block_start, static_cast<std::size_t>(block_size_footer + 8), block)) {
                    const uint64_t block_size_header = read_le64(block.data());
                    if (block_size_header == block_size_footer) {
                        std::size_t pos = 8;
                        const std::size_t pairs_end = block.size() - 24;
                        std::string v2_hex;
                        std::string v3_hex;
                        while (pos + 12 <= pairs_end) {
                            const uint64_t pair_len = read_le64(block.data() + pos);
                            pos += 8;
                            if (pair_len < 4 || pair_len > pairs_end - pos) break;
                            const uint32_t id = read_le32(block.data() + pos);
                            const uint8_t* val = block.data() + pos + 4;
                            const std::size_t val_len = static_cast<std::size_t>(pair_len - 4);
                            pos += static_cast<std::size_t>(pair_len);
                            if (id == kApkSigV3BlockId) {
                                extract_cert_from_v2v3_value(val, val_len, v3_hex);
                            } else if (id == kApkSigV2BlockId) {
                                extract_cert_from_v2v3_value(val, val_len, v2_hex);
                            }
                        }
                        if (!v3_hex.empty()) return v3_hex;
                        if (!v2_hex.empty()) return v2_hex;
                    }
                }
            }
        }
    }

    // 回退 v1 META-INF/*.RSA / *.EC / *.DSA。
    std::string v1_hex;
    if (extract_cert_from_v1_cd(ifs, cd_offset, cd_size, v1_hex)) {
        return v1_hex;
    }
    return "";
}

AppIdentity read_current_app_identity() {
    static std::once_flag once;
    static AppIdentity cached;
    std::call_once(once, []() {
        cached.package_name = read_package_name();
        const std::string apk_path = find_apk_path(cached.package_name);
        cached.cert_sha256_hex = extract_apk_cert_sha256_from_file(apk_path);
    });
    return cached;
}

}  // namespace pm_crypto
