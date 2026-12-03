import { useState } from "react";
import { Alert, Button, Modal, Radio, Segmented, Space } from "antd";
import { EditOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { FaqBlock, FaqDraft } from "../../types/faq";
import { FaqBlocksEditor } from "./FaqBlocksEditor";
import { FaqContentPreview } from "./FaqContentPreview";
import { FaqBasicFields, FaqTextEditor } from "./FaqTextEditor";

type Props = {
  draft: FaqDraft;
  isNew: boolean;
  saving: boolean;
  uploading: boolean;
  uploadProgress: number;
  error?: string;
  onChange: (next: FaqDraft) => void;
  onBlocksChange: (next: FaqBlock[]) => void;
  onUploadImage: (file: File) => Promise<void>;
  onClose: () => void;
  onSave: () => void;
};

export function FaqEditModal({
  draft,
  isNew,
  saving,
  uploading,
  uploadProgress,
  error,
  onChange,
  onBlocksChange,
  onUploadImage,
  onClose,
  onSave,
}: Props) {
  const [view, setView] = useState<"edit" | "preview">("edit");
  const blocks = draft.content?.blocks ?? [];
  const busy = saving || uploading;
  const canSave = Boolean(draft.title.trim()) && (draft.type === "text" ? Boolean(draft.answerHtml.trim()) : blocks.length > 0);

  return (
    <Modal
      open
      centered
      title={(
        <ModalTitle
          title={isNew ? "新增常见问题" : "编辑常见问题"}
          icon={<EditOutlined />}
          idText={!isNew ? draft.id : undefined}
        />
      )}
      width={MODAL_WIDTH.xl}
      maskClosable={false}
      closable={!busy}
      keyboard={!busy}
      onCancel={busy ? undefined : onClose}
      footer={(
        <Space>
          <Button disabled={busy} onClick={onClose}>取消</Button>
          <Button type="primary" loading={saving} disabled={uploading || !canSave} onClick={onSave}>
            保存问题
          </Button>
        </Space>
      )}
    >
      {error && (
        <Alert
          className="mb-3"
          type="error"
          showIcon
          message={error}
          description="若数据已被其他管理员更新，请保留当前内容并重新加载详情。"
        />
      )}
      {uploading && (
        <Alert
          className="mb-3"
          type="info"
          showIcon
          message={`图片上传中 ${uploadProgress}%（上传结束后可保存或取消）`}
        />
      )}
      <div className="mb-2 lg:hidden">
        <Segmented<"edit" | "preview">
          aria-label="常见问题编辑视图"
          value={view}
          onChange={setView}
          options={[
            { label: "编辑", value: "edit" },
            { label: "预览", value: "preview" },
          ]}
        />
      </div>
      <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,14fr)_minmax(0,10fr)]">
        <div className={`min-w-0 ${MODAL_BODY_SCROLL_CLASS} ${view === "edit" ? "" : "hidden lg:block"}`}>
          <FaqBasicFields
            draft={draft}
            disabled={busy}
            onChange={(patch) => onChange({ ...draft, ...patch })}
            extra={(
              <Space size={8}>
                <span className="text-xs pisa-text-secondary">类型</span>
                <Radio.Group
                  value={draft.type}
                  disabled={busy}
                  onChange={(e) => onChange({ ...draft, type: e.target.value })}
                  options={[
                    { label: "文字", value: "text" },
                    { label: "图文", value: "article" },
                  ]}
                />
              </Space>
            )}
          />
          {draft.type === "text" ? (
            <FaqTextEditor
              draft={draft}
              disabled={busy}
              showPreview={false}
              onChange={(answerHtml) => onChange({ ...draft, answerHtml })}
            />
          ) : (
            <div className="space-y-2">
              <div className="text-xs font-medium pisa-text-primary">图文内容块</div>
              <FaqBlocksEditor
                blocks={blocks}
                disabled={busy}
                onChange={onBlocksChange}
                onUpload={onUploadImage}
              />
            </div>
          )}
        </div>

        <aside
          aria-label="常见问题实时预览"
          className={`min-w-0 ${MODAL_BODY_SCROLL_CLASS} ${view === "preview" ? "" : "hidden lg:block"}`}
        >
          <div className="hidden text-xs font-semibold pisa-text-primary lg:block">实时预览</div>
          <div
            className="min-h-[260px] rounded-lg border p-4"
            style={{
              borderColor: "var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="mb-3 text-base font-semibold pisa-text-primary break-words">
              {draft.title || "问题标题"}
            </div>
            <FaqContentPreview type={draft.type} answerHtml={draft.answerHtml} blocks={blocks} />
          </div>
        </aside>
      </div>
    </Modal>
  );
}
