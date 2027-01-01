#!/usr/bin/env python3
"""从受管服务端配置派生 iOS 构建签名材料，生成文件不纳入 Git。"""
import argparse
import hashlib
import hmac
import os
from pathlib import Path
import secrets

IOS_DIR = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("keys", type=Path, help="包含 iOS Pepper 的环境配置文件")
    parser.add_argument("--debug-url", default="http://127.0.0.1:53380")
    args = parser.parse_args()
    # xcconfig 将 // 解析为注释，使用空变量保留 URL 中的斜线。
    debug_url = args.debug_url.replace("://", ":/$()/")
    keys = {}
    for line in args.keys.read_text().splitlines():
        if line and not line.lstrip().startswith("#") and "=" in line:
            name, value = line.split("=", 1)
            keys[name.strip()] = value.strip().strip('"\'')
    output = IOS_DIR / "build" / "signing"
    output.mkdir(parents=True, exist_ok=True)
    for configuration, prefix, app_id in (
        ("Debug", "ENC_V2_IOS_DEBUG", "cn.partialy.PisaMusic.debug"),
        ("Release", "ENC_V2_IOS", "cn.partialy.PisaMusic"),
    ):
        pepper = bytes.fromhex(keys[prefix + "_PEPPER"])
        if len(pepper) != 32:
            raise ValueError(f"{prefix}_PEPPER 必须为 32 字节")
        app_id = keys.get(prefix + "_APP_ID", app_id)
        master = hmac.digest(pepper, f"{app_id}|ios|v2".encode(), hashlib.sha256)
        mask = secrets.token_bytes(32)
        material = (mask + bytes(a ^ b for a, b in zip(mask, master))).hex()
        file = output / f"{configuration}Signing.xcconfig"
        fd = os.open(file, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as stream:
            stream.write(f"PISA_V2_SIGNING_MATERIAL = {material}\n")
            if configuration == "Debug":
                stream.write(f"PISA_DEBUG_BASE_URL = {debug_url}\n")
        os.chmod(file, 0o600)
        print(f"已生成 {configuration} 构建配置")


if __name__ == "__main__":
    main()
