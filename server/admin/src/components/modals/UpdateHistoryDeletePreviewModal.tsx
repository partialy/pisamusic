import {
  Alert,
  Descriptions,
  Modal,
  Tag,
  Typography,
} from "antd";
import { DeleteOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type {
  FileRecordInfo,
  ReleasePlatform,
  UpdateHistoryDeletionPreview,
} from "../../types/config";
import { RELEASE_PLATFORM_LABELS, RELEASE_PLATFORM_TAG_COLORS } from "../../utils/releaseFormHelpers";

const { Text } = Typography;

type Props = {
  preview: UpdateHistoryDeletionPreview;
  themeColor: string;
  deleting: boolean;
  onClose: () => void;
  onConfirm: () => void;
};

const ASSET_ORDER = ["installer", "latest-yml", "blockmap"];

function formatFileSize(size: number): string {
  if (!Number.isFinite(size) || size <= 0) return "-";
  const mb = size / 1024 / 1024;
  if (mb >= 1) return `${mb.toFixed(mb >= 10 ? 1 : 2)} MB`;
  return `${Math.max(1, Math.round(size / 1024))} KB`;
}

function assetTypeText(file: FileRecordInfo): string {
  if (file.assetType === "installer") return "安装包";
  if (file.assetType === "latest-yml") return "latest.yml";
  if (file.assetType === "blockmap") return "blockmap";
  return file.assetType || "其他文件";
}

function platformText(platform: string): string {
  return RELEASE_PLATFORM_LABELS[platform as ReleasePlatform] ?? platform;
}

function sortFiles(files: FileRecordInfo[]): FileRecordInfo[] {
  return [...files].sort((a, b) => {
    const aOrder = ASSET_ORDER.includes(a.assetType)
      ? ASSET_ORDER.indexOf(a.assetType)
      : ASSET_ORDER.length;
    const bOrder = ASSET_ORDER.includes(b.assetType)
      ? ASSET_ORDER.indexOf(b.assetType)
      : ASSET_ORDER.length;
    if (aOrder !== bOrder) return aOrder - bOrder;
    return a.fileName.localeCompare(b.fileName);
  });
}

export default function UpdateHistoryDeletePreviewModal({
  preview,
  deleting,
  onClose,
  onConfirm,
}: Props) {
  const files = sortFiles(preview.files);
  const { history } = preview;

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={<DeleteOutlined className="text-red-500" />}
          title="删除版本及文件确认"
          extra={
            <Tag color="geekblue" className="font-mono !mr-0">
              {history.version}
            </Tag>
          }
        />
      }
      width={MODAL_WIDTH.lg}
      onCancel={deleting ? undefined : onClose}
      closable={!deleting}
      maskClosable={!deleting}
      keyboard={!deleting}
      onOk={onConfirm}
      confirmLoading={deleting}
      okText="确认删除版本及文件"
      okButtonProps={{ danger: true }}
      cancelText="取消"
      destroyOnClose
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <Alert
          type="warning"
          showIcon
          message="发布历史记录将被逻辑删除"
          description={
            files.length > 0
              ? "下列关联的对象存储文件将被物理删除，本地文件记录将标记为已删除并同步清理关联引用。"
              : "该版本无关联已上传文件，仅清理版本历史记录。"
          }
        />

        <Descriptions
          bordered
          size="small"
          column={{ xs: 1, sm: 3 }}
          className="rounded-md overflow-hidden"
        >
          <Descriptions.Item label="平台">
            <Tag color={RELEASE_PLATFORM_TAG_COLORS[history.platform] ?? "default"}>
              {platformText(history.platform)}
            </Tag>
          </Descriptions.Item>
          <Descriptions.Item label="版本号">
            <Text strong className="font-mono text-xs">
              {history.version}
            </Text>
          </Descriptions.Item>
          <Descriptions.Item label="关联文件">
            <span className="font-bold text-red-600">{files.length} 个</span>
          </Descriptions.Item>
        </Descriptions>

        <div>
          <h4 className="mb-2 text-xs font-bold pisa-text-primary">
            将物理删除的文件对象：
          </h4>

          {files.length > 0 ? (
            <div className="space-y-2">
              {files.map((file) => (
                <div
                  key={file.id}
                  className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <Tag color="geekblue">{assetTypeText(file)}</Tag><Tag>{file.provider === "r2" ? "R2" : "七牛"}</Tag>
                      <Text strong className="font-mono text-xs pisa-text-primary break-all">
                        {file.fileName || file.id}
                      </Text>
                      <span className="text-xs pisa-text-tertiary">
                        ({formatFileSize(file.fileSize)})
                      </span>
                    </div>
                    <Tag color="error">将物理删除</Tag>
                  </div>

                  <div className="mt-2 grid grid-cols-1 gap-2 text-xs pisa-text-secondary sm:grid-cols-2">
                    <div>
                      <span className="font-semibold">对象 Key：</span>
                      <Text copyable={{ text: file.objectKey }} className="font-mono text-[11px] pisa-text-primary">
                        {file.objectKey}
                      </Text>
                    </div>
                    <div>
                      <span className="font-semibold">关联引用：</span>
                      <span>
                        {file.referencedBy.length
                          ? file.referencedBy.join("、")
                          : "无其他引用"}
                      </span>
                    </div>
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <div className="rounded-md border border-dashed border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-6 text-center text-xs pisa-text-tertiary">
              无关联文件需要物理删除
            </div>
          )}
        </div>
      </div>
    </Modal>
  );
}
