use std::env;
use std::fs;
use std::path::PathBuf;

const DEFAULT_DEV_DESKTOP_PEPPER_HEX: &str =
    "a7bdf544f7a2095579ebe6146a4cef28f5014fbe3f287dcc540f6f04a7a56b57";
const DEFAULT_DESKTOP_APP_ID: &str = "cn.partialy.yixi";
const DEFAULT_GATEWAY_SECRET: &[u8] = b"partialypartialypartialypartialy";
const DEFAULT_GATEWAY_AS: &[u8] = b"yixivip";
const LEGACY_GATEWAY_ENC_SECRET: &[u8] = b"pisamusicpartial";
const STR_XOR_KEY: u8 = 0x5d;

fn encode_xor_bytes(input: &[u8]) -> Vec<u8> {
    input
        .iter()
        .enumerate()
        .map(|(i, &b)| b ^ STR_XOR_KEY ^ ((i as u8).wrapping_mul(17)))
        .collect()
}

const PERM: [usize; 32] = [
    19, 3, 27, 8, 14, 31, 0, 22, 11, 25, 6, 16, 29, 1, 13, 20, 4, 28, 9, 23, 15, 2, 30, 7, 18, 12,
    24, 5, 21, 10, 26, 17,
];
const XOR_MASK: [u8; 32] = [
    91, 212, 47, 166, 131, 62, 241, 25, 119, 195, 82, 14, 233, 108, 55, 178, 73, 198, 33, 141, 250,
    110, 20, 156, 135, 42, 221, 99, 16, 175, 68, 203,
];
const ROT: [u32; 32] = [
    3, 5, 1, 7, 2, 6, 4, 1, 5, 3, 7, 2, 4, 6, 1, 5, 2, 7, 3, 4, 6, 1, 5, 2, 7, 3, 6, 4, 1, 5, 2, 3,
];

fn hex_val(b: u8) -> u8 {
    match b {
        b'0'..=b'9' => b - b'0',
        b'a'..=b'f' => b - b'a' + 10,
        b'A'..=b'F' => b - b'A' + 10,
        _ => panic!("YIXI_ENC_V2_PEPPER_HEX contains invalid hex character"),
    }
}

fn parse_hex_32(raw: &str) -> [u8; 32] {
    let s = raw.trim();
    assert!(
        s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit()),
        "YIXI_ENC_V2_PEPPER_HEX must be a 64-character hex string"
    );
    let bytes = s.as_bytes();
    let mut out = [0u8; 32];
    for i in 0..32 {
        out[i] = (hex_val(bytes[i * 2]) << 4) | hex_val(bytes[i * 2 + 1]);
    }
    out
}

fn fmt_u8_slice(slice: &[u8]) -> String {
    slice
        .iter()
        .map(|b| format!("{b}u8"))
        .collect::<Vec<_>>()
        .join(", ")
}

fn main() {
    println!("cargo:rerun-if-env-changed=YIXI_ENC_V2_PEPPER_HEX");
    println!("cargo:rerun-if-env-changed=YIXI_ENC_V2_APP_ID");

    let pepper_hex = env::var("YIXI_ENC_V2_PEPPER_HEX")
        .ok()
        .filter(|v| !v.trim().is_empty())
        .unwrap_or_else(|| DEFAULT_DEV_DESKTOP_PEPPER_HEX.to_string());
    let app_id = env::var("YIXI_ENC_V2_APP_ID")
        .ok()
        .map(|v| v.trim().to_string())
        .filter(|v| !v.is_empty())
        .unwrap_or_else(|| DEFAULT_DESKTOP_APP_ID.to_string());

    let pepper = parse_hex_32(&pepper_hex);
    let mut slots = [0u8; 32];
    for i in 0..32 {
        let rotated = pepper[i].rotate_left(ROT[i]);
        slots[PERM[i]] = rotated ^ XOR_MASK[i];
    }

    let perm_bytes: Vec<u8> = PERM.iter().map(|&v| v as u8).collect();
    let rot_bytes: Vec<u8> = ROT.iter().map(|&v| v as u8).collect();

    let gw_secret_enc = encode_xor_bytes(DEFAULT_GATEWAY_SECRET);
    let gw_as_enc = encode_xor_bytes(DEFAULT_GATEWAY_AS);
    let legacy_enc_secret = encode_xor_bytes(LEGACY_GATEWAY_ENC_SECRET);

    let generated = format!(
        "pub const PEPPER_PART_A: [u8; 16] = [{}];\n\
         pub const PEPPER_PART_B: [u8; 16] = [{}];\n\
         pub const PEPPER_PERM: [u8; 32] = [{}];\n\
         pub const PEPPER_XOR: [u8; 32] = [{}];\n\
         pub const PEPPER_ROT: [u8; 32] = [{}];\n\
         pub const DESKTOP_APP_ID: &str = {:?};\n\
         pub const DEFAULT_GW_SECRET_ENC: [u8; {}] = [{}];\n\
         pub const DEFAULT_GW_AS_ENC: [u8; {}] = [{}];\n\
         pub const LEGACY_GW_ENC_SECRET_ENC: [u8; {}] = [{}];\n\
         pub const STR_XOR_KEY: u8 = {}u8;\n",
        fmt_u8_slice(&slots[..16]),
        fmt_u8_slice(&slots[16..]),
        fmt_u8_slice(&perm_bytes),
        fmt_u8_slice(&XOR_MASK),
        fmt_u8_slice(&rot_bytes),
        app_id,
        gw_secret_enc.len(),
        fmt_u8_slice(&gw_secret_enc),
        gw_as_enc.len(),
        fmt_u8_slice(&gw_as_enc),
        legacy_enc_secret.len(),
        fmt_u8_slice(&legacy_enc_secret),
        STR_XOR_KEY,
    );

    let out_dir = PathBuf::from(env::var("OUT_DIR").expect("OUT_DIR missing"));
    fs::write(out_dir.join("generated_pepper.rs"), generated)
        .expect("failed to write generated_pepper.rs");

    let target_os = env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "windows" {
        println!("cargo:rustc-link-lib=bcrypt");
    } else if target_os == "macos" {
        println!("cargo:rustc-cdylib-link-arg=-Wl,-undefined,dynamic_lookup");
    }
}
