use crate::sha256::{constant_time_eq, secure_zero};

const SBOX: [u8; 256] = [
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
];

const RCON: [u8; 10] = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1b, 0x36];

#[inline]
fn xtime(x: u8) -> u8 {
    (x << 1) ^ if (x & 0x80) != 0 { 0x1b } else { 0x00 }
}

fn aes128_key_expansion(key: &[u8; 16]) -> [u8; 176] {
    let mut rk = [0u8; 176];
    rk[..16].copy_from_slice(key);
    for i in 4..44 {
        let mut temp = [
            rk[(i - 1) * 4],
            rk[(i - 1) * 4 + 1],
            rk[(i - 1) * 4 + 2],
            rk[(i - 1) * 4 + 3],
        ];
        if i % 4 == 0 {
            let t = temp[0];
            temp[0] = SBOX[temp[1] as usize] ^ RCON[i / 4 - 1];
            temp[1] = SBOX[temp[2] as usize];
            temp[2] = SBOX[temp[3] as usize];
            temp[3] = SBOX[t as usize];
        }
        for j in 0..4 {
            rk[i * 4 + j] = rk[(i - 4) * 4 + j] ^ temp[j];
        }
    }
    rk
}

fn aes128_encrypt_block(rk: &[u8; 176], input: &[u8; 16]) -> [u8; 16] {
    let mut s = [0u8; 16];
    for i in 0..16 {
        s[i] = input[i] ^ rk[i];
    }
    for round in 1..=10 {
        for byte in s.iter_mut() {
            *byte = SBOX[*byte as usize];
        }

        let t = s[1];
        s[1] = s[5];
        s[5] = s[9];
        s[9] = s[13];
        s[13] = t;
        s.swap(2, 10);
        s.swap(6, 14);
        let t2 = s[15];
        s[15] = s[11];
        s[11] = s[7];
        s[7] = s[3];
        s[3] = t2;

        if round < 10 {
            for c in 0..4 {
                let off = c * 4;
                let a0 = s[off];
                let a1 = s[off + 1];
                let a2 = s[off + 2];
                let a3 = s[off + 3];
                let xr = a0 ^ a1 ^ a2 ^ a3;
                s[off] = a0 ^ xr ^ xtime(a0 ^ a1);
                s[off + 1] = a1 ^ xr ^ xtime(a1 ^ a2);
                s[off + 2] = a2 ^ xr ^ xtime(a2 ^ a3);
                s[off + 3] = a3 ^ xr ^ xtime(a3 ^ a0);
            }
        }

        let k_off = round * 16;
        for i in 0..16 {
            s[i] ^= rk[k_off + i];
        }
    }
    s
}

#[inline]
fn inc32(ctr: &mut [u8; 16]) {
    let c = u32::from_be_bytes([ctr[12], ctr[13], ctr[14], ctr[15]]).wrapping_add(1);
    ctr[12..16].copy_from_slice(&c.to_be_bytes());
}

fn gf128_mul(x: &[u8; 16], y: &[u8; 16]) -> [u8; 16] {
    let mut z = [0u8; 16];
    let mut v = *y;
    for i in 0..128 {
        let bit = (x[i >> 3] >> (7 - (i & 7))) & 1;
        if bit != 0 {
            for j in 0..16 {
                z[j] ^= v[j];
            }
        }
        let lsb = v[15] & 1;
        for j in (1..16).rev() {
            v[j] = (v[j] >> 1) | ((v[j - 1] & 1) << 7);
        }
        v[0] >>= 1;
        if lsb != 0 {
            v[0] ^= 0xe1;
        }
    }
    z
}

fn ghash_update(h: &[u8; 16], y: &mut [u8; 16], data: &[u8]) {
    let mut offset = 0usize;
    while offset < data.len() {
        let mut block = [0u8; 16];
        let take = (data.len() - offset).min(16);
        block[..take].copy_from_slice(&data[offset..offset + take]);
        for i in 0..16 {
            y[i] ^= block[i];
        }
        *y = gf128_mul(y, h);
        offset += take;
    }
}

fn compute_gcm_tag(
    rk: &[u8; 176],
    h: &[u8; 16],
    j0: &[u8; 16],
    aad: &[u8],
    cipher: &[u8],
) -> [u8; 16] {
    let mut y = [0u8; 16];
    ghash_update(h, &mut y, aad);
    ghash_update(h, &mut y, cipher);
    let mut lens = [0u8; 16];
    lens[..8].copy_from_slice(&((aad.len() as u64) * 8).to_be_bytes());
    lens[8..16].copy_from_slice(&((cipher.len() as u64) * 8).to_be_bytes());
    ghash_update(h, &mut y, &lens);

    let mut s = aes128_encrypt_block(rk, j0);
    let mut tag = [0u8; 16];
    for i in 0..16 {
        tag[i] = y[i] ^ s[i];
    }
    secure_zero(&mut s);
    secure_zero(&mut y);
    tag
}

fn gctr(rk: &[u8; 176], icb: &[u8; 16], input: &[u8]) -> Vec<u8> {
    let mut out = vec![0u8; input.len()];
    let mut ctr = *icb;
    let mut offset = 0usize;
    while offset < input.len() {
        let mut stream = aes128_encrypt_block(rk, &ctr);
        let take = (input.len() - offset).min(16);
        for i in 0..take {
            out[offset + i] = input[offset + i] ^ stream[i];
        }
        secure_zero(&mut stream);
        inc32(&mut ctr);
        offset += take;
    }
    secure_zero(&mut ctr);
    out
}

pub fn aes_128_gcm_encrypt(
    key: &[u8; 16],
    iv: &[u8; 12],
    aad: &[u8],
    plain: &[u8],
) -> (Vec<u8>, [u8; 16]) {
    let mut rk = aes128_key_expansion(key);
    let mut h = aes128_encrypt_block(&rk, &[0u8; 16]);
    let mut j0 = [0u8; 16];
    j0[..12].copy_from_slice(iv);
    j0[15] = 0x01;
    let mut ctr = j0;
    inc32(&mut ctr);
    let cipher = gctr(&rk, &ctr, plain);
    let tag = compute_gcm_tag(&rk, &h, &j0, aad, &cipher);
    secure_zero(&mut rk);
    secure_zero(&mut h);
    secure_zero(&mut j0);
    secure_zero(&mut ctr);
    (cipher, tag)
}

pub fn aes_128_gcm_decrypt(
    key: &[u8; 16],
    iv: &[u8; 12],
    aad: &[u8],
    cipher: &[u8],
    tag: &[u8; 16],
) -> Option<Vec<u8>> {
    let mut rk = aes128_key_expansion(key);
    let mut h = aes128_encrypt_block(&rk, &[0u8; 16]);
    let mut j0 = [0u8; 16];
    j0[..12].copy_from_slice(iv);
    j0[15] = 0x01;
    let mut expected_tag = compute_gcm_tag(&rk, &h, &j0, aad, cipher);
    let ok = constant_time_eq(&expected_tag, tag);
    secure_zero(&mut expected_tag);
    if !ok {
        secure_zero(&mut rk);
        secure_zero(&mut h);
        secure_zero(&mut j0);
        return None;
    }
    let mut ctr = j0;
    inc32(&mut ctr);
    let plain = gctr(&rk, &ctr, cipher);
    secure_zero(&mut rk);
    secure_zero(&mut h);
    secure_zero(&mut j0);
    secure_zero(&mut ctr);
    Some(plain)
}

pub fn base64_encode(data: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((data.len() + 2) / 3) * 4);
    let mut i = 0usize;
    while i + 3 <= data.len() {
        let v = ((data[i] as u32) << 16) | ((data[i + 1] as u32) << 8) | (data[i + 2] as u32);
        out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
        out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
        out.push(ALPHABET[((v >> 6) & 0x3f) as usize] as char);
        out.push(ALPHABET[(v & 0x3f) as usize] as char);
        i += 3;
    }
    match data.len() - i {
        1 => {
            let v = (data[i] as u32) << 16;
            out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
            out.push('=');
            out.push('=');
        }
        2 => {
            let v = ((data[i] as u32) << 16) | ((data[i + 1] as u32) << 8);
            out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 6) & 0x3f) as usize] as char);
            out.push('=');
        }
        _ => {}
    }
    out
}

pub fn base64url_encode(data: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut out = String::with_capacity(((data.len() + 2) / 3) * 4);
    let mut i = 0usize;
    while i + 3 <= data.len() {
        let v = ((data[i] as u32) << 16) | ((data[i + 1] as u32) << 8) | (data[i + 2] as u32);
        out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
        out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
        out.push(ALPHABET[((v >> 6) & 0x3f) as usize] as char);
        out.push(ALPHABET[(v & 0x3f) as usize] as char);
        i += 3;
    }
    match data.len() - i {
        1 => {
            let v = (data[i] as u32) << 16;
            out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
        }
        2 => {
            let v = ((data[i] as u32) << 16) | ((data[i + 1] as u32) << 8);
            out.push(ALPHABET[((v >> 18) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 12) & 0x3f) as usize] as char);
            out.push(ALPHABET[((v >> 6) & 0x3f) as usize] as char);
        }
        _ => {}
    }
    out
}

fn b64url_val(c: u8) -> Option<u32> {
    match c {
        b'A'..=b'Z' => Some((c - b'A') as u32),
        b'a'..=b'z' => Some((c - b'a' + 26) as u32),
        b'0'..=b'9' => Some((c - b'0' + 52) as u32),
        b'-' => Some(62),
        b'_' => Some(63),
        _ => None,
    }
}

pub fn base64url_decode(input: &str) -> Option<Vec<u8>> {
    let mut bytes = input.as_bytes();
    while bytes.last() == Some(&b'=') {
        bytes = &bytes[..bytes.len() - 1];
    }
    if bytes.len() % 4 == 1 {
        return None;
    }
    let mut out = Vec::with_capacity((bytes.len() * 3) / 4);
    let mut i = 0usize;
    while i + 4 <= bytes.len() {
        let a = b64url_val(bytes[i])?;
        let b = b64url_val(bytes[i + 1])?;
        let c = b64url_val(bytes[i + 2])?;
        let d = b64url_val(bytes[i + 3])?;
        let v = (a << 18) | (b << 12) | (c << 6) | d;
        out.push(((v >> 16) & 0xff) as u8);
        out.push(((v >> 8) & 0xff) as u8);
        out.push((v & 0xff) as u8);
        i += 4;
    }
    match bytes.len() - i {
        2 => {
            let a = b64url_val(bytes[i])?;
            let b = b64url_val(bytes[i + 1])?;
            let v = (a << 18) | (b << 12);
            out.push(((v >> 16) & 0xff) as u8);
        }
        3 => {
            let a = b64url_val(bytes[i])?;
            let b = b64url_val(bytes[i + 1])?;
            let c = b64url_val(bytes[i + 2])?;
            let v = (a << 18) | (b << 12) | (c << 6);
            out.push(((v >> 16) & 0xff) as u8);
            out.push(((v >> 8) & 0xff) as u8);
        }
        _ => {}
    }
    Some(out)
}

#[cfg(windows)]
extern "system" {
    fn BCryptGenRandom(
        h_algorithm: *mut core::ffi::c_void,
        pb_buffer: *mut u8,
        cb_buffer: u32,
        dw_flags: u32,
    ) -> i32;
}

pub fn random_bytes(out: &mut [u8]) -> bool {
    if out.is_empty() {
        return true;
    }
    #[cfg(windows)]
    {
        const BCRYPT_USE_SYSTEM_PREFERRED_RNG: u32 = 0x0000_0002;
        if out.len() > u32::MAX as usize {
            return false;
        }
        let status = unsafe {
            BCryptGenRandom(
                std::ptr::null_mut(),
                out.as_mut_ptr(),
                out.len() as u32,
                BCRYPT_USE_SYSTEM_PREFERRED_RNG,
            )
        };
        if status != 0 {
            secure_zero(out);
            return false;
        }
        true
    }
    #[cfg(not(windows))]
    {
        use std::fs::File;
        use std::io::Read;
        let Ok(mut f) = File::open("/dev/urandom") else {
            return false;
        };
        if f.read_exact(out).is_err() {
            secure_zero(out);
            return false;
        }
        true
    }
}
