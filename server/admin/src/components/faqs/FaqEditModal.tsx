
import { Alert, Button, Input, InputNumber, Modal, Progress, Select } from "antd";
import { EditOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { QaBlock, QaFaqDraft } from "../../types/faq";
import { canSaveQaFaq, qaPermissions } from "../../utils/faqV2";
import { FaqBlocksEditor } from "./FaqBlocksEditor";
import { FaqV2Preview } from "./FaqV2Preview";

type Props = {
  draft: QaFaqDraft;
  isNew: boolean;
  saving: boolean;
  uploading: boolean;
  uploadProgress: number;
  error?: string;
  onChange: (next: QaFaqDraft) => void;
  onBlocksChange: (next: QaBlock[]) => void;
  onUploadImage: (file: File) => Promise<void>;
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
      <label className="block text-xs">问题标题
        <Input disabled={disabled} value={draft.title} maxLength={200} onChange={event => onChange({ ...draft, title: event.target.value })} />
      </label>
      <div className="grid grid-cols-2 gap-3">
        <label className="block text-xs">提问人展示名称
          <Input disabled={disabled} value={draft.askerName} maxLength={100}
            onChange={event => onChange({ ...draft, askerName: event.target.value })} />
        </label>
        <label className="block text-xs">评论权限
          <Select className="w-full" disabled={disabled} value={draft.permission} options={[...qaPermissions]}
            onChange={permission => onChange({ ...draft, permission })} />
        </label>
        <label className="block text-xs">排序
          <InputNumber className="w-full" precision={0} disabled={disabled} value={draft.sortOrder}
            onChange={sortOrder => onChange({ ...draft, sortOrder: sortOrder ?? 0 })} />
        </label>
        {showStatus && <label className="block text-xs">公开状态
          <Select className="w-full" disabled={disabled} value={draft.status}
            options={[{ label: "已公开", value: "published" }, { label: "已隐藏", value: "hidden" }]}
            onChange={status => onChange({ ...draft, status })} />
        </label>}
      </div>
      <label className="block text-xs">答案摘要
        <Input disabled={disabled} value={draft.answerSummary} maxLength={200} placeholder="留空则根据答案生成"
          onChange={event => onChange({ ...draft, answerSummary: event.target.value })} />
      </label>
    </div>
  );
}

export function FaqEditModal({
  draft, isNew, saving, uploading, uploadProgress, error, onChange, onBlocksChange, onUploadImage, onClose, onSave,
}: Props) {
  const busy = saving || uploading;
  return (
    <Modal
      open centered width={1080}
      title={<ModalTitle title={isNew ? "新增常见问题" : "编辑常见问题"} icon={<EditOutlined />} idText={draft.id} />}
      onCancel={onClose} maskClosable={false} keyboard={!busy}
      footer={[
        <Button key="cancel" onClick={onClose} disabled={busy}>取消</Button>,
        <Button key="save" type="primary" loading={saving} disabled={uploading || !canSaveQaFaq(draft)} onClick={onSave}>保存</Button>,
      ]}
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        {error && <Alert className="mb-3" type="error" showIcon message={error} />}
        {uploading && <Progress percent={uploadProgress} />}
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
          <div className="min-w-0 space-y-3">
            <FaqDraftFields draft={draft} disabled={busy} showStatus onChange={onChange} />
            <FaqBlocksEditor blocks={draft.content} disabled={busy} onChange={onBlocksChange} onUpload={onUploadImage} />
          </div>
          <FaqV2Preview title={draft.title} blocks={draft.content} />
        </div>
      </div>
    </Modal>
  );
}
