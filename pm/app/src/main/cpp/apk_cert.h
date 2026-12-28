#pragma once

#include <string>

namespace pm_crypto {

struct AppIdentity {
    std::string package_name;
    std::string cert_sha256_hex;
};

std::string extract_apk_cert_sha256_from_file(const std::string& apk_path);

AppIdentity read_current_app_identity();

}  // namespace pm_crypto
