cmake_minimum_required(VERSION 3.22.1)
project(pm_crypto CXX)

# 默认开发联调 Pepper（64 位小写 hex）。生产构建可通过 Gradle/CI 环境变量 PM_ENC_V2_PEPPER_HEX 注入独立机密覆盖。
set(PM_ENC_V2_PEPPER_HEX "" CACHE STRING "Optional 64-char hex pepper for V2 request encryption/signing")
option(PM_ENC_V2_USE_DEV_PEPPER "Use the Android development pepper even when an override is set" OFF)
set(_EFFECTIVE_PEPPER_HEX "${PM_ENC_V2_PEPPER_HEX}")
if(PM_ENC_V2_USE_DEV_PEPPER OR _EFFECTIVE_PEPPER_HEX STREQUAL "")
    set(_EFFECTIVE_PEPPER_HEX "49763541bbd1d5766342f04128933d05006232143399bc1c4464179d39ede501")
endif()
string(TOLOWER "${_EFFECTIVE_PEPPER_HEX}" _EFFECTIVE_PEPPER_HEX)
string(LENGTH "${_EFFECTIVE_PEPPER_HEX}" _PEPPER_LEN)
if(NOT _PEPPER_LEN EQUAL 64 OR NOT _EFFECTIVE_PEPPER_HEX MATCHES "^[0-9a-f]+$")
    message(FATAL_ERROR "PM_ENC_V2_PEPPER_HEX must be a 64-character hex string")
endif()

# 编译期生成分段置换 + 异或 + 位旋转掩码数组，避免完整 Pepper 明文落入 .rodata。
set(_PERM
    19 3 27 8 14 31 0 22 11 25 6 16 29 1 13 20
    4 28 9 23 15 2 30 7 18 12 24 5 21 10 26 17
)
set(_XOR
    91 212 47 166 131 62 241 25 119 195 82 14 233 108 55 178
    73 198 33 141 250 110 20 156 135 42 221 99 16 175 68 203
)
set(_ROT
    3 5 1 7 2 6 4 1 5 3 7 2 4 6 1 5
    2 7 3 4 6 1 5 2 7 3 6 4 1 5 2 3
)

# 初始化 32 个 slot 容器
foreach(_slot RANGE 0 31)
    set(_SLOT_VAL_${_slot} 0)
endforeach()

foreach(_i RANGE 0 31)
    math(EXPR _hex_pos "${_i} * 2")
    string(SUBSTRING "${_EFFECTIVE_PEPPER_HEX}" ${_hex_pos} 2 _byte_hex)
    math(EXPR _byte "0x${_byte_hex}")
    list(GET _PERM ${_i} _slot)
    list(GET _XOR ${_i} _xv)
    list(GET _ROT ${_i} _rv)
    # 编码方向：rotl8(byte, _rv) ^ _xv；运行期反向还原：rotr8(masked ^ _xv, _rv)
    math(EXPR _lshift "(${_byte} << ${_rv}) & 255")
    math(EXPR _rshift "(${_byte} >> (8 - ${_rv})) & 255")
    math(EXPR _rotl "(${_lshift} | ${_rshift}) & 255")
    math(EXPR _masked "(${_rotl} ^ ${_xv}) & 255")
    set(_SLOT_VAL_${_slot} ${_masked})
endforeach()

set(_PART_A "")
foreach(_s RANGE 0 15)
    string(APPEND _PART_A "${_SLOT_VAL_${_s}}u, ")
endforeach()
set(_PART_B "")
foreach(_s RANGE 16 31)
    string(APPEND _PART_B "${_SLOT_VAL_${_s}}u, ")
endforeach()
set(_PERM_STR "")
foreach(_v IN LISTS _PERM)
    string(APPEND _PERM_STR "${_v}u, ")
endforeach()
set(_XOR_STR "")
foreach(_v IN LISTS _XOR)
    string(APPEND _XOR_STR "${_v}u, ")
endforeach()
set(_ROT_STR "")
foreach(_v IN LISTS _ROT)
    string(APPEND _ROT_STR "${_v}u, ")
endforeach()

# 编译期混淆默认网关兜底密钥（partialypartialypartialypartialy）与默认 as（yixivip），避免明文落入 .rodata。
set(_GW_SECRET_ENC_STR "45u, 45u, 13u, 26u, 112u, 105u, 87u, 83u, 165u, 165u, 133u, 146u, 248u, 225u, 223u, 219u, 61u, 29u, 29u, 106u, 96u, 89u, 71u, 163u, 181u, 149u, 149u, 226u, 232u, 209u, 207u, 43u, ")
set(_GW_AS_ENC_STR "36u, 37u, 7u, 7u, 111u, 97u, 75u, ")

set(_GEN_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${_GEN_DIR}")
file(WRITE "${_GEN_DIR}/generated_pepper.h"
"#pragma once
#include <cstdint>
namespace pm_crypto {
static constexpr uint8_t kPepperPartA[16] = { ${_PART_A} };
static constexpr uint8_t kPepperPartB[16] = { ${_PART_B} };
static constexpr uint8_t kPepperPerm[32] = { ${_PERM_STR} };
static constexpr uint8_t kPepperXor[32] = { ${_XOR_STR} };
static constexpr uint8_t kPepperRot[32] = { ${_ROT_STR} };
static constexpr uint8_t kDefaultGwSecretEnc[32] = { ${_GW_SECRET_ENC_STR} };
static constexpr uint8_t kDefaultGwAsEnc[7] = { ${_GW_AS_ENC_STR} };
static constexpr uint8_t kStrXorKey = 0x5du;
} // namespace pm_crypto
")

add_library(pm_crypto SHARED
    sha256.cpp
    aes_gcm.cpp
    apk_cert.cpp
    key_vault.cpp
    jni_bridge.cpp
)

target_include_directories(pm_crypto PRIVATE "${_GEN_DIR}")

target_link_libraries(pm_crypto PRIVATE z)

target_compile_features(pm_crypto PRIVATE cxx_std_17)

target_compile_options(pm_crypto PRIVATE
    -O2
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -fstack-protector-strong
    -D_FORTIFY_SOURCE=2
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
)

target_link_options(pm_crypto PRIVATE
    # NDK r27 需要显式启用 16 KB ELF 段对齐。
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
    "-Wl,--version-script=${CMAKE_SOURCE_DIR}/exports.map"
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
)
