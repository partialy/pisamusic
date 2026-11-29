import { useState } from "react";
import { Alert, Button, Card, Input, message, Typography } from "antd";
import { CopyOutlined, KeyOutlined, UnlockOutlined } from "@ant-design/icons";
import { decrypt } from "../../api/crypto";
import { adminCardClasses } from "../../constants/theme";

const { Text } = Typography;
const FULL_KEY_REGEX = /^[0-9a-fA-F]{128}$/;

function extractEncData(input: string): string {
  const trimmed = input.trim();
  if (!trimmed) return "";
  try {
    const parsed = JSON.parse(trimmed) as unknown;
    if (typeof parsed === "string") return parsed.trim();
    if (parsed && typeof parsed === "object") {
      const encData = (parsed as { encData?: unknown }).encData;
      if (typeof encData === "string") return encData.trim();
      throw new Error("未找到 encData 字段");
    }
  } catch (e) {
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) throw e;
  }
  return trimmed;
}

function formatPlainText(plain: string): string {
  try {
    return JSON.stringify(JSON.parse(plain) as unknown, null, 2);
  } catch {
    return plain;
  }
}

export default function DecryptToolPage() {
  const [decryptKey, setDecryptKey] = useState("");
  const [cipherInput, setCipherInput] = useState("");
  const [decryptResult, setDecryptResult] = useState("");
  const [decryptError, setDecryptError] = useState<string | null>(null);
  const [decrypting, setDecrypting] = useState(false);

  const handleDecrypt = async () => {
    const fullKey = decryptKey.trim();
    if (!FULL_KEY_REGEX.test(fullKey)) {
      setDecryptError("x-pm-random 必须是 128 位十六进制 (hex) 字符串");
      setDecryptResult("");
      return;
    }
    let encData = "";
    try {
      encData = extractEncData(cipherInput);
    } catch {
      setDecryptError("密文格式不正确，请输入 encData 或完整的加密 JSON");
      setDecryptResult("");
      return;
    }
    if (!encData) {
      setDecryptError("密文不能为空");
      setDecryptResult("");
      return;
    }
    setDecrypting(true);
    setDecryptError(null);
    try {
      const plain = await decrypt(fullKey, encData);
      setDecryptResult(formatPlainText(plain));
    } catch {
      setDecryptResult("");
      setDecryptError("解密失败，请检查密文和 x-pm-random 是否对应匹配");
    } finally {
      setDecrypting(false);
    }
  };

  const copyDecryptResult = async () => {
    if (!decryptResult) return;
    try {
      await navigator.clipboard.writeText(decryptResult);
      void message.success("明文已复制到剪贴板！");
    } catch {
      window.alert("复制失败，请检查剪贴板权限。");
    }
  };

  return (
    <Card
      bordered={false}
      className={adminCardClasses}
      title={
        <div className="flex items-center gap-2">
          <KeyOutlined className="text-emerald-600 text-lg" />
          <span className="text-lg font-bold text-slate-800">加密响应本地解密工具</span>
          <Typography.Text type="secondary" className="text-xs">
            浏览器纯本地解密 · 无网络上报
          </Typography.Text>
        </div>
      }
    >
      <div className="space-y-4">
        <p className="text-xs text-slate-500 leading-relaxed">
          输入接口响应中的{" "}
          <code className="px-1 py-0.5 bg-slate-100 rounded font-mono text-slate-700">encData</code>{" "}
          和对应响应头中的{" "}
          <code className="px-1 py-0.5 bg-slate-100 rounded font-mono text-slate-700">x-pm-random</code>
          ，在浏览器本地解密排查，安全不泄露。
        </p>

        <div>
          <label className="block text-xs font-semibold text-slate-700 mb-1.5">
            响应头 x-pm-random <span className="text-slate-400 font-normal">(128 位十六进制密钥)</span>
          </label>
          <Input
            placeholder="例如 4a2f8c..."
            value={decryptKey}
            onChange={(e) => {
              setDecryptKey(e.target.value);
              if (decryptError) setDecryptError(null);
            }}
            className="font-mono text-xs"
          />
        </div>

        <div>
          <label className="block text-xs font-semibold text-slate-700 mb-1.5">
            密文 / 响应 JSON <span className="text-slate-400 font-normal">(可粘贴完整 JSON 或仅 encData 字符串)</span>
          </label>
          <Input.TextArea
            rows={4}
            placeholder='例如: {"isEnc": true, "encData": "..."}'
            value={cipherInput}
            onChange={(e) => {
              setCipherInput(e.target.value);
              if (decryptError) setDecryptError(null);
            }}
            className="font-mono text-xs"
          />
        </div>

        {decryptError && (
          <Alert type="error" showIcon message={decryptError} className="text-xs py-1.5" />
        )}

        <Button
          type="primary"
          icon={<UnlockOutlined />}
          loading={decrypting}
          onClick={() => void handleDecrypt()}
        >
          执行解密
        </Button>

        {decryptResult && (
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <Text strong className="text-xs text-slate-700">
                解密明文结果:
              </Text>
              <Button size="small" icon={<CopyOutlined />} onClick={() => void copyDecryptResult()}>
                复制明文
              </Button>
            </div>
            <pre className="min-h-36 max-h-96 overflow-auto whitespace-pre-wrap break-words rounded-xl border border-slate-200 bg-slate-900 px-4 py-3 font-mono text-xs text-emerald-400 leading-relaxed shadow-inner">
              {decryptResult}
            </pre>
          </div>
        )}
      </div>
    </Card>
  );
}
