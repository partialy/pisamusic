import { useEffect, useRef, useState } from "react";
import { Alert, Button, Checkbox, Modal, Progress, Table, Tag } from "antd";
import { completeCompression, readCompressionSource, uploadCompressedImage } from "../../api/files";
import type { FileRecordInfo } from "../../types/config";
import { compressManagedImage, readImageCompressionOptions, rememberImageCompressionOptions } from "../../utils/fileImageCompression";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { formatFileSize } from "../../utils/fileRecords";
import FileCompressionFields from "./FileCompressionFields";

type CompressionItem = {
  id: string;
  fileName: string;
  status: "pending" | "running" | "done" | "skipped" | "failed";
  detail?: string;
  savedBytes?: number;
};

type UploadedImage = { version: string; sessionId: string; originalBytes: number };

const statusLabels: Record<CompressionItem["status"], [string, string]> = {
  pending: ["待处理", "default"],
  running: ["处理中", "processing"],
  done: ["压缩成功", "success"],
  skipped: ["已跳过", "warning"],
  failed: ["失败", "error"],
};

export default function FileBatchCompressionModal({ files, onClose, onChanged }: {
  files: FileRecordInfo[];
  onClose: () => void;
  onChanged: () => void;
}) {
  const [items, setItems] = useState<CompressionItem[]>(() => files.map(({ id, fileName }) => ({ id, fileName, status: "pending" })));
  const [options, setOptions] = useState(readImageCompressionOptions);
  const [maxEdge, setMaxEdge] = useState<number>();
  const [allowStatic, setAllowStatic] = useState(false);
  const [started, setStarted] = useState(false);
  const [running, setRunning] = useState(false);
  const activeRequest = useRef<AbortController>();
  const uploadedImages = useRef(new Map<string, UploadedImage>());

  useEffect(() => () => activeRequest.current?.abort(), []);

  const done = items.filter(item => item.status === "done").length;
  const failed = items.filter(item => item.status === "failed").length;
  const skipped = items.filter(item => item.status === "skipped").length;
  const processed = done + failed + skipped;
  const savedBytes = items.reduce((sum, item) => sum + (item.savedBytes ?? 0), 0);

  async function confirm() {
    if (activeRequest.current) return;
    const targets = items.filter(item => item.status === (started ? "failed" : "pending"));
    if (!targets.length) return;

    const request = new AbortController();
    const { signal } = request;
    activeRequest.current = request;
    setStarted(true);
    setRunning(true);
    const targetIds = new Set(targets.map(item => item.id));
    setItems(previous => previous.map(item => targetIds.has(item.id) ? { ...item, status: "pending", detail: undefined } : item));

    const updateItem = (id: string, patch: Partial<CompressionItem>) => {
      if (!signal.aborted) setItems(previous => previous.map(item => item.id === id ? { ...item, ...patch } : item));
    };

    try {
      for (const { id } of targets) {
        if (signal.aborted) break;
        updateItem(id, { status: "running" });
        try {
          let uploaded = uploadedImages.current.get(id);
          if (!uploaded) {
            const source = await readCompressionSource(id, signal);
            if (source.mayHaveMultipleFrames && !allowStatic) {
              updateItem(id, { status: "skipped", detail: "可能包含动画或多帧，已保留原图" });
              continue;
            }
            const edge = Math.min(maxEdge ?? source.maxEdge, source.maxEdge);
            const output = await compressManagedImage(source.image, options, source.maxBytes, edge, signal);
            const sessionId = await uploadCompressedImage(id, source.version, output.file, undefined, signal);
            uploaded = { version: source.version, sessionId, originalBytes: source.image.size };
            uploadedImages.current.set(id, uploaded);
          }
          signal.throwIfAborted();
          const replacement = await completeCompression(id, uploaded.version, uploaded.sessionId);
          const bytes = uploaded.originalBytes - replacement.fileSize;
          uploadedImages.current.delete(id);
          updateItem(id, { status: "done", detail: `节省 ${formatFileSize(bytes)}`, savedBytes: bytes });
        } catch (error) {
          updateItem(id, { status: "failed", detail: error instanceof Error ? error.message : "压缩图片失败" });
        }
      }
    } finally {
      activeRequest.current = undefined;
      if (!signal.aborted) {
        setRunning(false);
        onChanged();
      }
    }
  }

  const close = () => { if (!activeRequest.current) onClose(); };
  return <Modal open width={MODAL_WIDTH.lg} title={<ModalTitle title="批量压缩图片" />} onCancel={close}
    closable={!running} maskClosable={!running} keyboard={!running}
    footer={[
      <Button key="close" disabled={running} onClick={close}>{started ? "关闭" : "取消"}</Button>,
      (!started || running || failed > 0) && <Button key="compress" type="primary" loading={running}
        onClick={() => void confirm()}>{!started ? "开始压缩" : running ? "正在压缩" : `重试失败项（${failed}）`}</Button>,
    ]}>
    <Alert className="!mb-3" type="info" showIcon message={`已选 ${items.length} 张可压缩图片`}
      description="所有图片共用输出格式、质量和长边设置。长边仍受每张图片的上限约束，原图保留为备份。" />
    <FileCompressionFields options={options} onOptionsChange={next => {
      setOptions(next);
      rememberImageCompressionOptions(next);
    }} maxEdge={maxEdge} onMaxEdgeChange={setMaxEdge} edgePlaceholder="按图片上限" disabled={started} />
    <Checkbox className="!mb-3" checked={allowStatic} disabled={started} onChange={event => setAllowStatic(event.target.checked)}>
      允许将可能包含动画或多帧的图片转为静态图
    </Checkbox>
    {started && <section className="mb-3" aria-label="压缩进度">
      <Progress percent={Math.round(processed * 100 / items.length)}
        status={running ? "active" : failed > 0 ? "exception" : "success"} />
      <div aria-live="polite">
        已处理 {processed}/{items.length} 张，成功 {done} 张，跳过 {skipped} 张，失败 {failed} 张
        {savedBytes > 0 && `，共节省 ${formatFileSize(savedBytes)}`}
      </div>
    </section>}
    <Table<CompressionItem> rowKey="id" size="small" bordered dataSource={items} pagination={false} scroll={{ y: 300 }} columns={[
      { title: "文件名", dataIndex: "fileName", ellipsis: true },
      { title: "状态", dataIndex: "status", width: 114, render: (status: CompressionItem["status"]) =>
        <Tag color={statusLabels[status][1]}>{statusLabels[status][0]}</Tag> },
      { title: "说明", dataIndex: "detail", width: "42%", render: detail => detail || "—" },
    ]} />
  </Modal>;
}
