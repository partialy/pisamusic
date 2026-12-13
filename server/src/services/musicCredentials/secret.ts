import { createCipheriv, createDecipheriv, randomBytes } from "node:crypto";

export class CredentialKeyError extends Error {
  constructor(public readonly reason: "missing" | "invalid") {
    super(reason === "missing" ? "未配置音源凭据加密密钥 MUSIC_CREDENTIALS_KEY，请在 Server 环境变量中配置后重启服务" : "音源凭据加密密钥 MUSIC_CREDENTIALS_KEY 格式错误，必须为 64 位十六进制字符");
    this.name = "CredentialKeyError";
  }
}

/** 独立部署密钥：32 字节随机值，使用 64 位十六进制编码。 */
function secretKey(): Buffer {
  const raw = process.env.MUSIC_CREDENTIALS_KEY ?? "";
  if (!raw) throw new CredentialKeyError("missing");
  if (!/^[a-f0-9]{64}$/i.test(raw)) throw new CredentialKeyError("invalid");
  return Buffer.from(raw, "hex");
}

export function encryptCredential(value: string, context: string): string {
  return sealCredentialSecret(value, context, secretKey());
}

export function decryptCredential(value: string, context: string): string {
  return openCredentialSecret(value, context, secretKey());
}

export function sealCredentialSecret(value: string, context: string, key: Buffer): string {
  const nonce = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, nonce, { authTagLength: 16 });
  cipher.setAAD(Buffer.from(context, "utf8"));
  const data = Buffer.concat([cipher.update(value, "utf8"), cipher.final()]);
  return ["v1", nonce.toString("base64url"), cipher.getAuthTag().toString("base64url"), data.toString("base64url")].join(".");
}

export function openCredentialSecret(value: string, context: string, key: Buffer): string {
  const [version, iv, tag, ciphertext, ...rest] = value.split(".");
  if (version !== "v1" || !iv || !tag || ciphertext === undefined || rest.length) throw new Error("音源凭据密文格式无效");
  const nonce = Buffer.from(iv, "base64url");
  const authTag = Buffer.from(tag, "base64url");
  if (nonce.length !== 12 || authTag.length !== 16) throw new Error("音源凭据密文格式无效");
  const decipher = createDecipheriv("aes-256-gcm", key, nonce, { authTagLength: 16 });
  decipher.setAAD(Buffer.from(context, "utf8"));
  decipher.setAuthTag(authTag);
  return Buffer.concat([decipher.update(Buffer.from(ciphertext, "base64url")), decipher.final()]).toString("utf8");
}
