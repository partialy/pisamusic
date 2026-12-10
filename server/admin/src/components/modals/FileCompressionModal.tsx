import { useEffect, useRef, useState } from "react";
import { Alert, Button, Image, Modal, Progress, Skeleton } from "antd";
import { uploadStorageFile } from "../../api/client";
import { completeCompression, prepareCompressionUpload, readCompressionSource } from "../../api/files";
import type { FileRecordInfo } from "../../types/config";
import { compressManagedImage } from "../../utils/fileImageCompression";
import { formatFileSize } from "../../utils/fileRecords";

type Preview = Awaited<ReturnType<typeof compressManagedImage>> & {
  originalUrl: string; compressedUrl: string; originalBytes: number; version: string;
};

export default function FileCompressionModal({ file, onClose, onChanged }: {
  file: FileRecordInfo; onClose: () => void; onChanged: (replacement: FileRecordInfo) => void;
}) {
  const [preview, setPreview] = useState<Preview>();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [progress, setProgress] = useState(0);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const uploadedSession = useRef<string>();

  useEffect(() => {
    const request = new AbortController();
    const urls: string[] = [];
    setLoading(true);
    setError("");
    setPreview(undefined);
    uploadedSession.current = undefined;
    void (async () => {
      const source = await readCompressionSource(file.id, request.signal);
      const output = await compressManagedImage(source.image, source.mimeType, source.maxBytes, request.signal);
      if (request.signal.aborted) return;
      const originalUrl = URL.createObjectURL(source.image);
      const compressedUrl = URL.createObjectURL(output.file);
      urls.push(originalUrl, compressedUrl);
      setPreview({ ...output, originalUrl, compressedUrl, originalBytes: source.image.size, version: source.version });
    })().catch(err => {
      if (!request.signal.aborted) setError(err instanceof Error ? err.message : "图片压缩失败");
    }).finally(() => { if (!request.signal.aborted) setLoading(false); });
    return () => {
      request.abort();
      urls.forEach(url => URL.revokeObjectURL(url));
    };
  }, [file.id, attempt]);

  async function confirm() {
    if (!preview || saving) return;
    setSaving(true);
    setError("");
    try {
      if (!uploadedSession.current) {
        setProgress(0);
        const ticket = await prepareCompressionUpload(file.id, preview.version, preview.file);
        if (!ticket.sessionId) throw new Error("上传会话不完整");
        await uploadStorageFile(preview.file, ticket, setProgress);
        uploadedSession.current = ticket.sessionId;
      }
      const replacement = await completeCompression(file.id, preview.version, uploadedSession.current);
      onChanged(replacement);
    } catch (err) {
      setError(err instanceof Error ? err.message : "替换图片失败");
    } finally { setSaving(false); }
  }

  const describe = (dimensions: { width: number; height: number }, bytes: number) =>
    `${dimensions.width} × ${dimensions.height} · ${formatFileSize(bytes)}`;
  return <Modal open width={720} title="压缩并替换图片"
    onOk={() => void confirm()} okText="确认替换" cancelText="取消" onCancel={onClose}
    confirmLoading={saving} okButtonProps={{ disabled: !preview }} cancelButtonProps={{ disabled: saving }}
    closable={!saving} maskClosable={!saving} keyboard={!saving}>
    {error && <Alert className="!mb-3" type="error" showIcon message={error}
      action={!saving && <Button size="small" onClick={() => setAttempt(value => value + 1)}>重新压缩</Button>} />}
    {loading ? <Skeleton active /> : preview && <>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
        <section>
          <h3>原图</h3>
          <p>{describe(preview.originalSize, preview.originalBytes)}</p>
          <Image src={preview.originalUrl} alt="原图" width="100%" style={{ objectFit: "contain", maxHeight: 216 }} />
        </section>
        <section>
          <h3>压缩后</h3>
          <p>{describe(preview.newSize, preview.file.size)} · 节省 {formatFileSize(preview.originalBytes - preview.file.size)}</p>
          <Image src={preview.compressedUrl} alt="压缩后图片" width="100%" style={{ objectFit: "contain", maxHeight: 216 }} />
        </section>
      </div>
      {saving && <Progress percent={progress} status="active" />}
    </>}
  </Modal>;
}
