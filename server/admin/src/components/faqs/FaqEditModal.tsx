import { useState } from "react";
import { Alert, Button, Input, InputNumber, Modal, Select, Tabs } from "antd";
import { EditOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { QaFaqDraft } from "../../types/faq";
import type { PmDoc } from "../../shared/pmDoc/protocol";
import { canSaveQaFaq, qaPermissions } from "../../utils/faqV2";
import { PmDocEditor } from "../pmDoc/PmDocEditor";
import { PmDocPreview } from "../pmDoc/PmDocPreview";

type Props = {
  draft: QaFaqDraft;
  isNew: boolean;
  saving: boolean;
  uploading: boolean;
  uploadProgress: number;
  error?: string;
  onChange: (next: QaFaqDraft) => void;
  onContentChange: (next: PmDoc) => void;
  onUploadImage: (file: File, onProgress?: (percent: number) => void) => Promise<{ fileId: string; url: string }>;
  onClose: () => void;
  onSave: () => void;
};

type FieldsProps = {
  draft: QaFaqDraft;
  disabled: boolean;
  showStatus?: boolean;
  onChange: (next: QaFaqDraft) => void;
};

export function FaqDraftFields({ draft, disabled, showStatus, onChange }: FieldsProps) {
  return (
    <div className="space-y-3">
      <label className="block text-xs">
        问题标题
        <Input
          disabled={disabled}
          value={draft.title}
          maxLength={200}
          onChange={(event) => onChange({ ...draft, title: event.target.value })}
        />
      </label>
      <div className="grid grid-cols-2 gap-3">
        <label className="block text-xs">
          提问人展示名称
          <Input
            disabled={disabled}
            value={draft.askerName}
            maxLength={100}
            onChange={(event) => onChange({ ...draft, askerName: event.target.value })}
          />
        </label>
        <label className="block text-xs">
          评论权限
          <Select
            className="w-full"
            disabled={disabled}
            value={draft.permission}
            options={[...qaPermissions]}
            onChange={(permission) => onChange({ ...draft, permission })}
          />
        </label>
        <label className="block text-xs">
          排序
          <InputNumber
            className="w-full"
            precision={0}
            disabled={disabled}
            value={draft.sortOrder}
            onChange={(sortOrder) => onChange({ ...draft, sortOrder: sortOrder ?? 0 })}
          />
        </label>
        {showStatus && (
          <label className="block text-xs">
            公开状态
            <Select
              className="w-full"
              disabled={disabled}
              value={draft.status}
              options={[
                { label: "已公开", value: "published" },
                { label: "已隐藏", value: "hidden" },
              ]}
              onChange={(status) => onChange({ ...draft, status })}
            />
          </label>
        )}
      </div>
      <label className="block text-xs">
        答案摘要
        <Input
          disabled={disabled}
          value={draft.answerSummary}
          maxLength={200}
          placeholder="留空则根据答案自动生成"
          onChange={(event) => onChange({ ...draft, answerSummary: event.target.value })}
        />
      </label>
    </div>
  );
}

export function FaqEditModal({
  draft,
  isNew,
  saving,
  uploading,
  uploadProgress,
  error,
  onChange,
  onContentChange,
  onUploadImage,
  onClose,
  onSave,
}: Props) {
  const [activeTab, setActiveTab] = useState<"blocks" | "meta">("blocks");
  const busy = saving || uploading;

  return (
    <Modal
      open
      centered
      width={MODAL_WIDTH.wide}
      title={<ModalTitle title={isNew ? "新增常见问题" : "编辑常见问题"} icon={<EditOutlined />} idText={draft.id} />}
      onCancel={busy ? undefined : onClose}
      closable={!busy}
      maskClosable={false}
      keyboard={!busy}
      footer={[
        <Button key="cancel" onClick={onClose} disabled={busy}>
          取消
        </Button>,
        <Button key="save" type="primary" loading={saving} disabled={uploading || !canSaveQaFaq(draft)} onClick={onSave}>
          保存
        </Button>,
      ]}
    >
      {error && <Alert className="mb-3" type="error" showIcon message={error} />}

      <Tabs
        activeKey={activeTab}
        onChange={(key) => setActiveTab(key as "blocks" | "meta")}
        items={[
          {
            key: "blocks",
            label: `答案编排 (${draft.content.blocks.length})`,
            children: (
              <div className="space-y-3">
                <Input
                  disabled={busy}
                  value={draft.title}
                  maxLength={200}
                  addonBefore="问题标题"
                  placeholder="请输入常见问题标题"
                  onChange={(event) => onChange({ ...draft, title: event.target.value })}
                />
                <PmDocEditor
                  value={draft.content}
                  preset="faq"
                  disabled={saving}
                  imageUploader={{
                    uploading,
                    uploadProgress,
                    upload: onUploadImage,
                  }}
                  onChange={onContentChange}
                  previewTitle={draft.title || "未填写标题"}
                />
              </div>
            ),
          },
          {
            key: "meta",
            label: "基础信息",
            children: (
              <div className={`grid grid-cols-1 gap-5 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)] ${MODAL_BODY_SCROLL_CLASS}`}>
                <div className="min-w-0">
                  <FaqDraftFields draft={draft} disabled={busy} showStatus onChange={onChange} />
                </div>
                <PmDocPreview doc={draft.content} title={draft.title || "未填写标题"} />
              </div>
            ),
          },
        ]}
      />
    </Modal>
  );
}
