import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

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
  execFileSync(
    "cargo",
    ["build", "--release", "--manifest-path", manifestPath],
    {
      cwd: projectRoot,
      stdio: "inherit",
      env: process.env,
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
