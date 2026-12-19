import { Button, Drawer, Space, Tag, Typography } from "antd";
import type { FileRecordInfo } from "../../types/config";
import { canCompressFile, formatFileSize, fileUsageText as usageText, fileAssetTypeText as assetTypeText } from "../../utils/fileRecords";
import FileImagePreview from "./FileImagePreview";
import FileAvatarOwner from "./FileAvatarOwner";

const { Text } = Typography;

type Props = {
  file: FileRecordInfo;
  themeColor?: string;
  onClose: () => void;
  onCompress: () => void;
};

function formatDate(ts: number | null): string {
  if (!ts) return "-";
  return new Date(ts).toLocaleString("zh-CN", { hour12: false });
}

function referencesText(file: FileRecordInfo): string {
  return file.referencedBy.length ? file.referencedBy.join("、") : "无引用";
}

function statusTag(file: FileRecordInfo) {
  if (file.status === "pending") return <Tag color="warning" style={{ marginInlineEnd: 0 }}>待上传</Tag>;
  if (file.status === "uploaded") return <Tag color="success" style={{ marginInlineEnd: 0 }}>已上传</Tag>;
  return <Tag color="default" style={{ marginInlineEnd: 0 }}>已删除</Tag>;
}

export default function FileRecordDetailModal({ file, onClose, onCompress }: Props) {
  const platformVersion = [file.platform, file.version].filter(Boolean).join(" / ") || "-";

  return (
    <Drawer
      open
      title={`文件详情 · ${file.fileName || file.id}`}
      width="min(440px, 92vw)"
      onClose={onClose}
      destroyOnHidden
      extra={<Space>
        {canCompressFile(file) && <Button size="small" onClick={onCompress}>压缩并替换</Button>}
        <Button size="small" onClick={onClose}>关闭</Button>
      </Space>}
    >
      <FileImagePreview key={file.id} file={file} />
      <div className="pisa-drawer-list">
        {(file.usageType === "account-avatar" || file.usageType === "im-attachment") && <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">关联用户</span>
          <span className="pisa-drawer-val"><FileAvatarOwner file={file} onNavigate={onClose} /></span>
        </div>}
        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">记录 ID</span>
          <span className="pisa-drawer-val">
            <Text copyable={{ text: file.id }} className="pisa-mono">
              {file.id}
            </Text>
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">文件名</span>
          <span className="pisa-drawer-val pisa-mono">{file.fileName || "-"}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">存储服务</span>
          <span className="pisa-drawer-val">
            <Tag color={file.provider === "r2" ? "orange" : "blue"} style={{ marginInlineEnd: 0 }}>
              {file.provider === "r2" ? "Cloudflare R2" : "七牛"}
            </Tag>
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">Bucket 空间</span>
          <span className="pisa-drawer-val pisa-mono">{file.bucket || "-"}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">文件状态</span>
          <span className="pisa-drawer-val">{statusTag(file)}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">用途</span>
          <span className="pisa-drawer-val">
            <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>{usageText(file)}</Tag>
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">资源类型</span>
          <span className="pisa-drawer-val">
            <Tag color="cyan" style={{ marginInlineEnd: 0 }}>{assetTypeText(file)}</Tag>
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">平台 / 版本</span>
          <span className="pisa-drawer-val pisa-mono">{platformVersion}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">MIME 类型</span>
          <span className="pisa-drawer-val pisa-mono">{file.mimeType || "-"}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">文件大小</span>
          <span className="pisa-drawer-val pisa-mono">
            {formatFileSize(file.fileSize)}（{file.fileSize || 0} bytes）
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">上传时间</span>
          <span className="pisa-drawer-val pisa-mono">{formatDate(file.createdAt)}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">删除时间</span>
          <span className="pisa-drawer-val pisa-mono">{formatDate(file.deletedAt)}</span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">对象路径</span>
          <span className="pisa-drawer-val">
            <Text copyable={{ text: file.objectKey }} className="pisa-mono">
              {file.objectKey || "-"}
            </Text>
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">Hash / ETag</span>
          <span className="pisa-drawer-val">
            {file.hash ? (
              <Text copyable={{ text: file.hash }} className="pisa-mono">
                {file.hash}
              </Text>
            ) : (
              "-"
            )}
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">下载入口地址</span>
          <span className="pisa-drawer-val">
            {file.downloadUrl ? (
              <a
                href={file.downloadUrl}
                target="_blank"
                rel="noreferrer"
                className="pisa-mono underline"
                style={{ color: "var(--pisa-shell-accent-text, #1677ff)" }}
              >
                {file.downloadUrl}
              </a>
            ) : (
              "-"
            )}
          </span>
        </div>

        <div className="pisa-drawer-row">
          <span className="pisa-drawer-key">当前关联引用</span>
          <span className="pisa-drawer-val">{referencesText(file)}</span>
        </div>
      </div>
    </Drawer>
  );
}
