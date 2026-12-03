import { useCallback, useEffect } from "react";
import { Alert, Button, Input, message, Empty, Space } from "antd";
import { CopyOutlined, DeleteOutlined, UnlockOutlined } from "@ant-design/icons";
import { decrypt } from "../../api/crypto";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";

const FULL_KEY_REGEX = /^[0-9a-fA-F]{128}$/;
const ROUTE_KEY = "decryptTool";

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
  } catch (error) {
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) throw error;
  }
  return trimmed;
}

function formatPlainText(plain: string): string {
  try { return JSON.stringify(JSON.parse(plain) as unknown, null, 2); }
  catch { return plain; }
}

type Workspace = { key: string; cipher: string; result?: string; error?: string; pending?: symbol };
const INITIAL: Workspace = { key: "", cipher: "", result: undefined, error: undefined, pending: undefined };

export default function DecryptToolPage() {
  const { registerPageActions, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>(ROUTE_KEY, INITIAL);
  const { key, cipher, result, error, pending } = snapshot;
  const [messageApi, messageHolder] = message.useMessage();
  const clear = useCallback(() => {
    if (update(INITIAL)) setTabDirty(ROUTE_KEY, false);
  }, [update, setTabDirty]);
  useEffect(() => {
    registerPageActions({ refresh: clear });
    return () => registerPageActions(null);
  }, [registerPageActions, clear]);

  function change(patch: Partial<Workspace>) {
    const next = { ...read(), ...patch, result: undefined, error: undefined, pending: undefined };
    if (update(next)) setTabDirty(ROUTE_KEY, Boolean(next.key || next.cipher));
  }

  async function handleDecrypt() {
    const current = read();
    const fullKey = current.key.trim();
    if (current.pending) return;
    if (!FULL_KEY_REGEX.test(fullKey)) {
      update({ error: "x-pm-random 必须是 128 位十六进制字符串", result: undefined });
      return;
    }
    let encData: string;
    try { encData = extractEncData(current.cipher); }
    catch {
      update({ error: "密文格式不正确，请输入 encData 或完整的加密 JSON", result: undefined });
      return;
    }
    if (!encData) { update({ error: "密文不能为空", result: undefined }); return; }
    const request = Symbol();
    if (!update({ pending: request, error: undefined, result: undefined })) return;
    try {
      const plain = await decrypt(fullKey, encData);
      if (read().pending === request) update({ result: formatPlainText(plain), pending: undefined });
    } catch {
      if (read().pending === request) update({ error: "解密失败，请检查密文与 x-pm-random 是否匹配", result: undefined, pending: undefined });
    }
  }

  async function copyResult() {
    if (result === undefined) return;
    try {
      await navigator.clipboard.writeText(result);
      void messageApi.success("明文已复制");
    } catch {
      void messageApi.error("复制失败，请检查剪贴板权限或手动复制明文");
    }
  }

  return <div className="pisa-page">
    {messageHolder}
    <header className="pisa-page-header">
      <div><h2 className="pisa-panel-title" id="admin-config-decrypt-tool">本地加解密</h2><p className="pisa-page-desc">在浏览器本地解密接口响应，不向服务端发送密钥、密文或明文。</p></div>
      <Space><Button icon={<DeleteOutlined />} disabled={!key && !cipher && result === undefined} onClick={clear}>清空</Button><Button type="primary" icon={<UnlockOutlined />} loading={Boolean(pending)} onClick={() => void handleDecrypt()}>执行解密</Button></Space>
    </header>
    <div className="grid grid-cols-1 xl:grid-cols-2 gap-4">
      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">解密参数</h2></div>
        <div className="pisa-panel-body space-y-4">
          <div>
            <label htmlFor="decrypt-key" className="block text-sm font-medium mb-2">响应头 x-pm-random</label>
            <Input.Password id="decrypt-key" autoComplete="off" value={key} onChange={e => change({ key: e.target.value })} placeholder="输入 128 位十六进制密钥" className="font-mono" />
          </div>
          <div>
            <label htmlFor="decrypt-cipher" className="block text-sm font-medium mb-2">密文 / 响应 JSON</label>
            <Input.TextArea id="decrypt-cipher" rows={12} value={cipher} onChange={e => change({ cipher: e.target.value })} placeholder='例如：{"isEnc": true, "encData": "..."}' className="font-mono" />
          </div>
          {error && <Alert type="error" showIcon message={error} />}
          <p className="pisa-text-secondary text-xs">密钥、密文及结果仅保留在当前登录工作区内存中，清空、关闭或刷新此标签后移除。</p>
        </div>
      </section>
      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">解密明文</h2><Button size="small" icon={<CopyOutlined />} disabled={result === undefined} onClick={() => void copyResult()}>复制明文</Button></div>
        <div className="pisa-panel-body">
          {result === undefined ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={pending ? "正在解密" : "解密结果将在此显示"} /> :
            <pre className="min-h-36 max-h-[65vh] overflow-auto whitespace-pre-wrap break-all rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3 pisa-text-primary font-mono text-xs leading-relaxed">{result}</pre>}
        </div>
      </section>
    </div>
  </div>;
}
