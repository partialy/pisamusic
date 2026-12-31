import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseEnv } from "node:util";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const projectRoot = path.resolve(__dirname, "..");
const crateDir = path.join(projectRoot, "native", "pm-crypto-desktop");
const manifestPath = path.join(crateDir, "Cargo.toml");
const outDir = path.join(projectRoot, "native", "dist");
const outFile = path.join(outDir, "pm_crypto_desktop.node");

function resolveCompiledLibrary() {
  if (process.platform === "win32") {
    return path.join(crateDir, "target", "release", "pm_crypto_desktop.dll");
  }
  if (process.platform === "darwin") {
    return path.join(crateDir, "target", "release", "libpm_crypto_desktop.dylib");
  }
  return path.join(crateDir, "target", "release", "libpm_crypto_desktop.so");
}

function main() {
  let fileEnv = {};
  try {
    fileEnv = parseEnv(fs.readFileSync(path.join(projectRoot, ".env"), "utf8"));
  } catch (error) {
    if (error.code !== "ENOENT") throw error;
  }

  const pepper = fileEnv.YIXI_ENC_V2_PEPPER_HEX?.trim() || process.env.YIXI_ENC_V2_PEPPER_HEX?.trim();
  if (!pepper) {
    throw new Error("[build:native] 缺少 YIXI_ENC_V2_PEPPER_HEX，请在 yixi/.env 或系统环境变量中配置发布密钥");
  }
  if (!/^[a-f0-9]{64}$/i.test(pepper)) {
    throw new Error("[build:native] YIXI_ENC_V2_PEPPER_HEX 必须是 64 位十六进制字符串");
  }

  const buildEnv = { ...process.env, YIXI_ENC_V2_PEPPER_HEX: pepper };
  const appId = fileEnv.YIXI_ENC_V2_APP_ID?.trim();
  if (appId) buildEnv.YIXI_ENC_V2_APP_ID = appId;

  execFileSync(
    "cargo",
    ["build", "--release", "--manifest-path", manifestPath],
    {
      cwd: projectRoot,
      stdio: "inherit",
      env: buildEnv,
    },
  );

  const built = resolveCompiledLibrary();
  if (!fs.existsSync(built)) {
    throw new Error(`[build:native] 未找到编译产物: ${built}`);
  }
  fs.mkdirSync(outDir, { recursive: true });
  fs.copyFileSync(built, outFile);
  const sizeKb = (fs.statSync(outFile).size / 1024).toFixed(1);
  console.log(`[build:native] 已生成 ${outFile} (${sizeKb} KiB)`);
}

main();
