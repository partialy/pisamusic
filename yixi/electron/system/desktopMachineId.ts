import { execFile } from "node:child_process";
import { readFileSync } from "node:fs";
import { promisify } from "node:util";

const execFileAsync = promisify(execFile);

export type DesktopMachineIdentity = {
  hardwareId?: string;
  osMachineId?: string;
};

const PLACEHOLDER_MACHINE_IDS = new Set([
  "03000200-0400-0500-0006-000700080009",
  "00000000-0000-0000-0000-000000000000",
  "ffffffff-ffff-ffff-ffff-ffffffffffff",
  "default string",
  "to be filled by o.e.m.",
  "not specified",
  "not applicable",
  "none",
  "unknown",
  "null",
  "undefined",
  "empty",
  "n/a",
  "system serial number",
  "chassis serial number",
  "base board serial number",
  "invalid",
  "123456789",
  "1234567890",
]);

export function isPlaceholderDesktopMachineId(raw: string): boolean {
  const normalized = raw.trim().replace(/^\{+|\}+$/g, "").toLowerCase();
  if (!normalized || normalized.length < 6 || normalized.length > 128) return true;
  if (PLACEHOLDER_MACHINE_IDS.has(normalized)) return true;
  const compact = normalized.replace(/[-_\s]/g, "");
  if (!compact) return true;
  return /^0+$/.test(compact) || /^f+$/.test(compact) || /^(.)\1+$/.test(compact);
}

export function normalizeDesktopMachineId(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const normalized = raw.trim().replace(/^\{+|\}+$/g, "").toLowerCase();
  if (!normalized || isPlaceholderDesktopMachineId(normalized)) return undefined;
  return normalized;
}

export function parseWindowsCimUuidOutput(stdout: string): string | undefined {
  const lines = stdout.split(/\r?\n/);
  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line || line.toLowerCase() === "uuid") continue;
    const normalized = normalizeDesktopMachineId(line);
    if (normalized) return normalized;
  }
  return undefined;
}

export function parseWindowsMachineGuidOutput(stdout: string): string | undefined {
  const match = stdout.match(/MachineGuid\s+REG_SZ\s+(.+)/i);
  if (!match?.[1]) return undefined;
  return normalizeDesktopMachineId(match[1]);
}

export function parseMacIoPlatformUuidOutput(stdout: string): string | undefined {
  const match = stdout.match(/"IOPlatformUUID"\s*=\s*"([^"]+)"/i);
  if (!match?.[1]) return undefined;
  return normalizeDesktopMachineId(match[1]);
}

async function execCommand(file: string, args: string[], timeoutMs: number): Promise<string> {
  try {
    const { stdout } = await execFileAsync(file, args, {
      windowsHide: true,
      timeout: timeoutMs,
      encoding: "utf8",
    });
    return typeof stdout === "string" ? stdout : String(stdout ?? "");
  } catch {
    return "";
  }
}

async function collectWindowsHardwareId(): Promise<string | undefined> {
  const cimOutput = await execCommand(
    "powershell.exe",
    [
      "-NoProfile",
      "-NonInteractive",
      "-ExecutionPolicy",
      "Bypass",
      "-Command",
      "(Get-CimInstance -ClassName Win32_ComputerSystemProduct).UUID",
    ],
    2500,
  );
  const cimId = parseWindowsCimUuidOutput(cimOutput);
  if (cimId) return cimId;

  const wmicOutput = await execCommand("wmic", ["csproduct", "get", "uuid"], 2000);
  return parseWindowsCimUuidOutput(wmicOutput);
}

async function collectWindowsMachineGuid(): Promise<string | undefined> {
  const primary = await execCommand(
    "reg.exe",
    ["query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid", "/reg:64"],
    1500,
  );
  const primaryId = parseWindowsMachineGuidOutput(primary);
  if (primaryId) return primaryId;

  const fallback = await execCommand(
    "reg.exe",
    ["query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid"],
    1500,
  );
  return parseWindowsMachineGuidOutput(fallback);
}

function readTrimmedFile(filePath: string): string {
  try {
    return readFileSync(filePath, "utf8");
  } catch {
    return "";
  }
}

async function collectDesktopMachineIdentity(): Promise<DesktopMachineIdentity> {
  if (process.platform === "win32") {
    const [hardwareId, osMachineId] = await Promise.all([
      collectWindowsHardwareId(),
      collectWindowsMachineGuid(),
    ]);
    return {
      ...(hardwareId ? { hardwareId } : {}),
      ...(osMachineId ? { osMachineId } : {}),
    };
  }

  if (process.platform === "darwin") {
    const output = await execCommand("ioreg", ["-rd1", "-c", "IOPlatformExpertDevice"], 2000);
    const hardwareId = parseMacIoPlatformUuidOutput(output);
    return hardwareId ? { hardwareId } : {};
  }

  if (process.platform === "linux") {
    const hardwareId = normalizeDesktopMachineId(readTrimmedFile("/sys/class/dmi/id/product_uuid"));
    const osMachineId =
      normalizeDesktopMachineId(readTrimmedFile("/etc/machine-id")) ??
      normalizeDesktopMachineId(readTrimmedFile("/var/lib/dbus/machine-id"));
    return {
      ...(hardwareId ? { hardwareId } : {}),
      ...(osMachineId ? { osMachineId } : {}),
    };
  }

  return {};
}

let cachedPromise: Promise<DesktopMachineIdentity> | undefined;

export function getDesktopMachineIdentity(): Promise<DesktopMachineIdentity> {
  if (!cachedPromise) {
    cachedPromise = collectDesktopMachineIdentity();
  }
  return cachedPromise;
}

export function preloadDesktopMachineIdentity(): void {
  void getDesktopMachineIdentity();
}
