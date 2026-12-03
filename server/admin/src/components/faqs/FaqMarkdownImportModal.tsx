import { useRef, useState } from "react";
import { Alert, Button, Modal, Space, Tag, Typography, Upload } from "antd";
import { FileTextOutlined, InboxOutlined } from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { readFaqMarkdownFile, type FaqImportResult } from "../../utils/faqMarkdown";
import type { FaqBatchDraft } from "../../types/faq";

export function FaqMarkdownImportModal({
  onClose,
  onParsed,
}: {
  onClose: () => void;
  onParsed: (drafts: FaqBatchDraft[]) => void;
}) {
  const generation = useRef(0);
  const [result, setResult] = useState<FaqImportResult | null>(null);
  const [name, setName] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  async function read(file: File) {
    const id = ++generation.current;
    setName(file.name);
    setResult(null);
    setError("");
    setLoading(true);
    try {
      const data = await readFaqMarkdownFile(file);
      if (id === generation.current) setResult(data);
    } catch (e) {
      if (id === generation.current) setError(e instanceof Error ? e.message : "文件解析失败");
    } finally {
      if (id === generation.current) setLoading(false);
    }
  }

  function rejectMultiple() {
    generation.current++;
    setLoading(false);
    setName("");
    setResult(null);
    setError("每次只能选择或拖入一个 Markdown 文件");
  }

  function close() {
    generation.current++;
    onClose();
  }

  return (
    <Modal
      open
      centered
      title={<ModalTitle title="文件导入常见问题" icon={<FileTextOutlined />} />}
      width={MODAL_WIDTH.lg}
      maskClosable={false}
      onCancel={close}
      footer={(
        <Space>
          <Button onClick={close}>取消</Button>
          <Button
            type="primary"
            disabled={loading || !result?.items.length}
            onClick={() => {
              if (result?.items.length) onParsed(result.items);
            }}
          >
            编辑成功的 {result?.items.length ?? 0} 条问题
          </Button>
        </Space>
      )}
    >
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <div
          onDropCapture={(event) => {
            if (event.dataTransfer.files.length > 1) {
              event.preventDefault();
              event.stopPropagation();
              rejectMultiple();
            }
          }}
        >
          <Upload.Dragger
            accept=".md"
            multiple={false}
            showUploadList={false}
            fileList={[]}
            disabled={loading}
            onDrop={(event) => {
              if (event.dataTransfer.files.length > 1) rejectMultiple();
            }}
            beforeUpload={(file, fileList) => {
              if (fileList.length !== 1) {
                rejectMultiple();
                return Upload.LIST_IGNORE;
              }
              void read(file);
              return Upload.LIST_IGNORE;
            }}
          >
            <p className="ant-upload-drag-icon"><InboxOutlined /></p>
            <p className="ant-upload-text">{loading ? "正在解析文件…" : "点击或拖入 Markdown 文件"}</p>
            <p className="ant-upload-hint">单个 .md，UTF-8，最大 5 MiB，最多 99 个问题</p>
          </Upload.Dragger>
        </div>

        <details className="text-sm">
          <summary className="cursor-pointer pisa-text-primary">查看导入格式</summary>
          <pre
            className="mt-2 whitespace-pre-wrap rounded-lg border p-3 pisa-mono"
            style={{
              borderColor: "var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            {["---", "", "## 1. 问题标题？", "", "```html", "<p>正文内容。</p>", "```", "", "---"].join("\n")}
          </pre>
          <p className="mt-1 text-xs pisa-text-secondary">
            每个问题必须包含分隔线、编号标题和完整 HTML 代码块。仅导入文字问题，异常块不会被解析或保存。
          </p>
        </details>

        {error && <Alert type="error" showIcon message={error} />}

        {result && (
          <>
            <Typography.Text strong>{name}</Typography.Text>
            <Space wrap>
              <Tag>识别 {result.candidateCount}</Tag>
              <Tag color="green">成功 {result.items.length}</Tag>
              <Tag color="red">异常 {result.issues.length}</Tag>
            </Space>
            {result.issues.length > 0 && (
              <Alert
                type="warning"
                showIcon
                message="异常问题不会导入"
                description={(
                  <div className="max-h-52 space-y-2 overflow-auto">
                    {result.issues.map((issue) => (
                      <div key={issue.blockIndex}>
                        第 {issue.blockIndex} 个问题（第 {issue.startLine}–{issue.endLine} 行）：第 {issue.errorLine} 行，{issue.message}
                      </div>
                    ))}
                  </div>
                )}
              />
            )}
            {result.warnings.length > 0 && (
              <Alert
                type="info"
                showIcon
                message="请核对重复编号或标题"
                description={(
                  <div className="max-h-32 overflow-auto">
                    {result.warnings.map((warning, index) => (
                      <div key={index}>{warning}</div>
                    ))}
                  </div>
                )}
              />
            )}
            {result.items.length > 0 && (
              <div
                className="max-h-44 overflow-auto rounded-lg border"
                style={{ borderColor: "var(--pisa-page-line)" }}
              >
                {result.items.map((item, idx) => (
                  <div
                    key={item.id}
                    className="break-words px-3 py-2 text-sm pisa-text-primary"
                    style={idx > 0 ? { borderTop: "1px solid var(--pisa-page-line)" } : undefined}
                  >
                    {item.sortOrder}. {item.title}
                  </div>
                ))}
              </div>
            )}
            <p className="text-xs pisa-text-secondary">
              确认后可逐条修改标题、正文、排序及显隐；只有在编辑弹窗点击保存后才写入数据库。
            </p>
          </>
        )}
      </div>
    </Modal>
  );
}
