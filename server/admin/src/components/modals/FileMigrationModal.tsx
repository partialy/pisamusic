import { useState } from "react";
import { Alert, List, Modal, Space, Typography, message } from "antd";
import { previewFileMigration, startFileMigration, type MigrationPreview } from "../../api/fileMigrations";
import type { FileRecordInfo } from "../../types/config";
import { fileProviderName } from "../../utils/fileRecords";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { formatFileSize } from "../tabs/FileManagementTab";

export default function FileMigrationModal({ files, onClose, onStarted }: {
  files: FileRecordInfo[];
  onClose: () => void;
  onStarted: () => void;
}) {
  const source = files[0].provider;
  const targetProvider = source === "qiniu" ? "r2" : "qiniu";
  const [preview, setPreview] = useState<MigrationPreview>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit() {
    setBusy(true);
    setError("");
    const input = { ids: files.map(file => file.id), targetProvider } as const;
    try {
      if (!preview) {
        setPreview(await previewFileMigration(input));
        return;
      }
      await startFileMigration(input);
      void message.success("迁移已入队，复制校验完成后自动切换");
      onStarted();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "迁移请求失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal open title={<ModalTitle title="迁移文件" />} width={MODAL_WIDTH.md} onCancel={busy ? undefined : onClose}
      closable={!busy} maskClosable={!busy} keyboard={!busy}
      okText={preview ? "开始复制" : "检查迁移"} cancelText="取消" cancelButtonProps={{ disabled: busy }}
      confirmLoading={busy} onOk={() => void submit()}>
      <Space direction="vertical" size="middle" style={{ display: "flex" }}>
        <Typography.Text strong>{fileProviderName(source)} → {fileProviderName(targetProvider)}</Typography.Text>
        <Typography.Text>{preview
          ? `共 ${preview.items.length} 个文件，${formatFileSize(preview.totalBytes)}。PC 更新文件按版本整组迁移。`
          : `已选 ${files.length} 个文件。校验完成后自动使用目标仓，原仓副本保留供验证和回滚。`}</Typography.Text>
        {error && <Alert type="error" showIcon message={error} />}
        {preview && <List size="small" bordered dataSource={preview.items} style={{ maxHeight: 330, overflowY: "auto" }}
          renderItem={(item) => (
            <List.Item>
              <Space direction="vertical" size={0}>
                <Typography.Text>{item.fileName}</Typography.Text>
                <Typography.Text type="secondary">
                  {item.sourceBucket} → {item.targetBucket}{item.hasOldLink ? " · 可能有历史直链" : ""}
                </Typography.Text>
              </Space>
            </List.Item>
          )} />}
      </Space>
    </Modal>
  );
}
