import { useState } from "react";
import {
  Alert,
  Button,
  Card,
  ConfigProvider,
  DatePicker,
  Form,
  Input,
  Modal,
  Switch,
  Tabs,
  Tag,
  Typography,
} from "antd";
import { NotificationOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { uploadAnnouncementImage } from "../../api/client";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { Announcement, ReleaseConfig } from "../../types/config";
import type { PmDoc } from "../../shared/pmDoc/protocol";
import { AnnouncementDeliveryFields, AnnouncementGotoFields } from "../announcements/AnnouncementDeliveryFields";
import { PmDocEditor } from "../pmDoc/PmDocEditor";
import { PmDocPreview } from "../pmDoc/PmDocPreview";

const { Text } = Typography;

type Props = {
  editing: Announcement;
  isNew: boolean;
  releases?: ReleaseConfig;
  saving: boolean;
  uploadingBlock?: number;
  onUploadStateChange: (block?: number) => void;
  error?: string;
  onClose: () => void;
  onChange: (next: Announcement) => void;
  onContentChange: (update: (content: PmDoc) => PmDoc) => void;
  onSave: () => void;
};

export default function NoticeModal({
  editing,
  isNew,
  releases,
  saving,
  uploadingBlock,
  onUploadStateChange,
  error,
  onClose,
  onChange,
  onContentChange,
  onSave,
}: Props) {
  const [activeTab, setActiveTab] = useState<"blocks" | "meta">("blocks");
  const [uploadProgress, setUploadProgress] = useState(0);
  const uploading = uploadingBlock !== undefined;
  const busy = saving || uploading;
  const parsedTime = editing.time ? dayjs(editing.time) : null;
  const datePickerValue = parsedTime && parsedTime.isValid() ? parsedTime : null;

  const previewFooter = (
    <>
      {editing.showGotoButton && editing.gotoAction && <Button size="small">前往</Button>}
      <Button size="small" type="primary">
        {editing.confirmText || "我知道了"}
      </Button>
    </>
  );

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={<NotificationOutlined className="text-indigo-500" />}
          title={isNew ? "发布新公告" : "编辑公告"}
          extra={<Tag className="!mr-0">PMDoc v1</Tag>}
          idText={!isNew ? editing.id : undefined}
        />
      }
      width={MODAL_WIDTH.wide}
      onCancel={busy ? undefined : onClose}
      closable={!busy}
      maskClosable={false}
      keyboard={!busy}
      footer={[
        <Button key="cancel" disabled={busy} onClick={onClose}>
          取消
        </Button>,
        <Button key="save" type="primary" disabled={uploading} loading={saving} onClick={onSave}>
          保存公告
        </Button>,
      ]}
      destroyOnClose
    >
      {error && <Alert className="mb-3" type="error" showIcon message={error} />}

      <Tabs
        activeKey={activeTab}
        onChange={(key) => setActiveTab(key as "blocks" | "meta")}
        items={[
          {
            key: "blocks",
            label: `内容编排 (${editing.content.blocks.length})`,
            children: (
              <PmDocEditor
                value={editing.content}
                preset="announcement"
                disabled={saving}
                imageUploader={{
                  uploading,
                  uploadProgress,
                  upload: async (file, onProgress) => {
                    onUploadStateChange(0);
                    setUploadProgress(0);
                    try {
                      return await uploadAnnouncementImage(file, editing.id, (p) => {
                        setUploadProgress(p);
                        onProgress(p);
                      });
                    } finally {
                      onUploadStateChange();
                      setUploadProgress(0);
                    }
                  },
                }}
                onChange={(next) => onContentChange(() => next)}
                renderPreview={({ platform, doc }) => (
                  <PmDocPreview
                    doc={doc}
                    title="系统公告"
                    subtitle={`${editing.publisher || "PisaMusic Team"} · ${editing.time || "刚刚"}`}
                    platform={platform}
                    footer={previewFooter}
                  />
                )}
              />
            ),
          },
          {
            key: "meta",
            label: "基础信息与投放规则",
            children: (
              <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,5fr)_minmax(0,3fr)]">
                <div className="min-w-0">
                  <ConfigProvider componentDisabled={saving}>
                    <Form layout="vertical" component={false}>
                      <fieldset disabled={saving} className={`min-w-0 ${MODAL_BODY_SCROLL_CLASS}`}>
                        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                          <Form.Item label="发布人" htmlFor="announcement-publisher" className="!mb-0">
                            <Input
                              id="announcement-publisher"
                              value={editing.publisher}
                              onChange={(e) => onChange({ ...editing, publisher: e.target.value })}
                              placeholder="例如: 官方运营团队"
                            />
                          </Form.Item>

                          <Form.Item label="展示时间" htmlFor="announcement-time" className="!mb-0">
                            <DatePicker
                              id="announcement-time"
                              showTime={{ format: "HH:mm" }}
                              format="YYYY-MM-DD HH:mm"
                              value={datePickerValue}
                              onChange={(val) =>
                                onChange({ ...editing, time: val ? val.format("YYYY-MM-DD HH:mm") : "" })
                              }
                              className="w-full font-mono"
                              placeholder="选择展示时间"
                            />
                          </Form.Item>
                        </div>

                        <Form.Item label="确认按钮文案" htmlFor="announcement-confirm-text" className="!mb-0">
                          <Input
                            id="announcement-confirm-text"
                            value={editing.confirmText}
                            onChange={(e) => onChange({ ...editing, confirmText: e.target.value })}
                            placeholder="例如: 知道了 / 我已了解"
                          />
                        </Form.Item>

                        <Card size="small" title="展示规则">
                          <div className="space-y-3">
                            <div className="flex items-center justify-between">
                              <div>
                                <Text strong className="text-xs block">
                                  启用公告
                                </Text>
                                <span className="text-xs pisa-text-secondary">
                                  关闭后客户端不会拉取该公告
                                </span>
                              </div>
                              <Switch
                                aria-label="启用公告"
                                checked={editing.enabled !== false}
                                onChange={(val) => onChange({ ...editing, enabled: val })}
                              />
                            </div>

                            <div className="flex items-center justify-between">
                              <div>
                                <Text strong className="text-xs block">
                                  每次都展示
                                </Text>
                                <span className="text-xs pisa-text-secondary">
                                  开启后不依赖客户端已读状态，每次进入均会弹窗
                                </span>
                              </div>
                              <Switch
                                aria-label="每次都展示"
                                checked={Boolean(editing.showEveryTime)}
                                onChange={(val) => onChange({ ...editing, showEveryTime: val })}
                              />
                            </div>

                            <AnnouncementGotoFields announcement={editing} onChange={onChange} />
                          </div>
                        </Card>

                        <AnnouncementDeliveryFields announcement={editing} releases={releases} onChange={onChange} />
                      </fieldset>
                    </Form>
                  </ConfigProvider>
                </div>
                <aside
                  data-announcement-preview
                  aria-label="公告草稿预览"
                  className={`min-w-0 ${MODAL_BODY_SCROLL_CLASS}`}
                >
                  <PmDocPreview
                    doc={editing.content}
                    title="系统公告"
                    subtitle={`${editing.publisher || "PisaMusic Team"} · ${editing.time || "刚刚"}`}
                    footer={previewFooter}
                  />
                </aside>
              </div>
            ),
          },
        ]}
      />
    </Modal>
  );
}
