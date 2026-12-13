import { useEffect, useRef, useState } from "react";
import { Alert, Button, Form, Input, Modal, Space, Table, Tag, Upload } from "antd";
import { CopyOutlined, DownloadOutlined, KeyOutlined, UploadOutlined } from "@ant-design/icons";
import {
  CREDENTIAL_TRANSFER_FILE_BYTES,
  exportCredentials,
  importCredentials,
  previewCredentialImport,
  type CredentialSource,
  type CredentialTransferExport,
  type CredentialTransferResult,
  type CredentialTransferStatus,
} from "../../api/musicCredentials";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";

type Props = { onClose: () => void; sourceLabel: (source: CredentialSource) => string } & (
  | { mode: "export"; rows: readonly { id: string; name: string }[] }
  | { mode: "import"; onImported: () => void }
);

const STATUS: Record<CredentialTransferStatus, { label: string; color: string }> = {
  ready: { label: "可导入", color: "blue" },
  imported: { label: "已导入，待启用", color: "success" },
  duplicate: { label: "重复，跳过", color: "default" },
  contribution_conflict: { label: "凭据归属冲突", color: "warning" },
  multiple_matches: { label: "目标站有多条匹配", color: "warning" },
  device_conflict: { label: "设备绑定冲突", color: "warning" },
  contributor_missing: { label: "目标站缺少投稿人", color: "warning" },
  contributor_conflict: { label: "投稿人匹配冲突", color: "warning" },
};

export default function CredentialTransferDialog(props: Props) {
  const [exported, setExported] = useState<CredentialTransferExport>();
  const [file, setFile] = useState<{ name: string; bundle: unknown }>();
  const [transferKey, setTransferKey] = useState("");
  const [preview, setPreview] = useState<CredentialTransferResult>();
  const [result, setResult] = useState<CredentialTransferResult>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [copied, setCopied] = useState(false);
  const pending = useRef<AbortController | null>(null);
  useEffect(() => () => pending.current?.abort(), []);

  async function run<T>(action: (signal: AbortSignal) => Promise<T>, complete: (value: T) => void) {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    setError("");
    try {
      const value = await action(controller.signal);
      if (!controller.signal.aborted) complete(value);
    } catch (err) {
      if (!controller.signal.aborted) setError(err instanceof Error ? err.message : "凭据迁移失败，请重试");
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  function selectFile(selected: File) {
    setPreview(undefined);
    setFile(undefined);
    void run(async () => {
      if (selected.size > CREDENTIAL_TRANSFER_FILE_BYTES) throw new Error("凭据迁移包不能超过 700 KiB");
      try {
        const bundle: unknown = JSON.parse(await selected.text());
        if (!bundle || typeof bundle !== "object" || Array.isArray(bundle)) throw new Error();
        return { name: selected.name, bundle };
      } catch {
        throw new Error("无法读取凭据迁移包，请选择导出的 JSON 文件");
      }
    }, setFile);
  }

  async function copyTransferKey(data: CredentialTransferExport) {
    try {
      await navigator.clipboard.writeText(data.transferKey);
      setCopied(true);
      setError("");
    } catch {
      setError("无法访问剪贴板，请显示密钥后手动复制");
    }
  }

  function downloadBundle(data: CredentialTransferExport) {
    const url = URL.createObjectURL(new Blob([JSON.stringify(data.bundle)], { type: "application/json" }));
    const link = document.createElement("a");
    link.href = url;
    link.download = `pisa-music-credentials-${data.bundle.id}.json`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  const summary = result ?? preview;
  const ready = preview?.entries.filter(entry => entry.status === "ready").length ?? 0;
  const imported = result?.entries.filter(entry => entry.status === "imported").length ?? 0;

  function handleImportAction() {
    if (props.mode !== "import" || !file || !transferKey.trim()) return;
    if (!preview) {
      handlePreview();
      return;
    }
    const expectedContributorIds = preview.entries.map(entry => entry.targetContributor?.id ?? null);
    void run(signal => importCredentials(file.bundle, transferKey, expectedContributorIds, signal), value => {
      setResult(value);
      setTransferKey("");
      setFile(undefined);
      if (value.entries.some(entry => entry.status === "imported")) props.onImported();
    });
  }

  function handlePreview() {
    if (!file || !transferKey.trim()) return;
    void run(signal => previewCredentialImport(file.bundle, transferKey, signal), setPreview);
  }

  const title = props.mode === "export" ? "导出凭据迁移包" : "导入凭据迁移包";
  return (
    <Modal
      open
      centered
      title={<ModalTitle icon={<KeyOutlined />} title={title} />}
      width={MODAL_WIDTH.md}
      classNames={{ body: MODAL_BODY_SCROLL_CLASS }}
      onCancel={props.onClose}
      closable={!busy}
      keyboard={!busy}
      maskClosable={false}
      footer={
        <Space>
          <Button onClick={props.onClose} disabled={busy}>{result || exported ? "关闭" : "取消"}</Button>
          {props.mode === "import" && preview && !result && (
            <Button onClick={handlePreview} disabled={busy}>重新预览</Button>
          )}
          {props.mode === "export" ? (
            exported
              ? <Button type="primary" icon={<DownloadOutlined />} onClick={() => downloadBundle(exported)}>下载加密包</Button>
              : <Button type="primary" loading={busy} onClick={() => void run(
                signal => exportCredentials(props.rows.map(row => row.id), signal), setExported,
              )}>生成加密包</Button>
          ) : !result && (
            <Button
              type="primary"
              loading={busy}
              disabled={!file || !transferKey.trim() || Boolean(preview && !ready)}
              onClick={handleImportAction}
            >
              {preview ? `导入 ${ready} 条凭据` : "预览导入"}
            </Button>
          )}
        </Space>
      }
    >
      <div className="space-y-3 pt-2">
        {error && <Alert type="error" showIcon message={error} />}
        {props.mode === "export" && (exported ? (
          <>
            <Alert type="success" showIcon message={`已生成 ${exported.count} 条凭据的迁移包`} />
            <Form.Item label="迁移密钥" className="mb-0">
              <Space.Compact block>
                <Input.Password aria-label="迁移密钥" value={exported.transferKey} readOnly autoComplete="off" />
                <Button icon={<CopyOutlined />} onClick={() => void copyTransferKey(exported)}>{copied ? "已复制" : "复制"}</Button>
              </Space.Compact>
            </Form.Item>
            <p className="pisa-text-secondary text-sm">导入需要文件和密钥，请分开保存和交付。</p>
          </>
        ) : (
          <>
            <Alert type="info" showIcon message={`将导出 ${props.rows.length} 条凭据的完整认证信息`} />
            {props.rows.length === 1 && <p className="break-words text-sm">{props.rows[0]?.name}</p>}
          </>
        ))}
        {props.mode === "import" && !result && (
          <>
            <Space wrap>
              <Upload
                accept=".json,application/json"
                showUploadList={false}
                disabled={busy}
                beforeUpload={(selected) => { selectFile(selected); return false; }}
              >
                <Button icon={<UploadOutlined />} disabled={busy}>{file ? "更换迁移包" : "选择迁移包"}</Button>
              </Upload>
              {file && <span className="break-all">{file.name}</span>}
            </Space>
            <Form.Item label="迁移密钥" className="mb-0">
              <Input.Password
                aria-label="迁移密钥"
                autoComplete="off"
                maxLength={64}
                value={transferKey}
                disabled={busy}
                onChange={event => { setTransferKey(event.target.value); setPreview(undefined); }}
              />
            </Form.Item>
          </>
        )}
        {summary && (
          <>
            <Alert
              type={result && imported ? "success" : "info"}
              showIcon
              message={result ? `已导入 ${imported} 条，跳过 ${summary.entries.length - imported} 条`
                : `可导入 ${ready} 条，跳过 ${summary.entries.length - ready} 条`}
              description={summary.entries.some(entry => entry.origin === "contributed")
                ? "投稿凭据按同一 Pisa 账号匹配归属。缺少投稿人时，先在目标站注册或同步该账号再预览。导入默认停用，支持检测的投稿用「重检」恢复。"
                : "导入的账号默认停用，支持账号检测的音源可先检测，再手动启用。"}
            />
            <Table
              size="small"
              bordered
              rowKey="key"
              pagination={false}
              scroll={{ x: 610, y: 330 }}
              dataSource={summary.entries.map((entry, index) => ({ ...entry, key: index }))}
              columns={[
                { title: "音源", dataIndex: "source", render: (source: CredentialSource) => props.sourceLabel(source) },
                { title: "凭据名称", dataIndex: "name", ellipsis: true },
                { title: "归属", key: "owner", render: (_, entry) => entry.origin === "contributed"
                  ? entry.targetContributor?.username ?? "用户投稿" : "管理员" },
                { title: "优先级", dataIndex: "priority", align: "right" },
                { title: "设备绑定", dataIndex: "hasDevice", render: (hasDevice: boolean) => hasDevice ? "有" : "—" },
                { title: "结果", dataIndex: "status", render: (status: CredentialTransferStatus) =>
                  <Tag color={STATUS[status].color}>{STATUS[status].label}</Tag> },
              ]}
            />
          </>
        )}
      </div>
    </Modal>
  );
}
