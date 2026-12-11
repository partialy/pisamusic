import { useEffect, useRef, useState } from "react";
import { Alert, Button, Checkbox, Image, InputNumber, Modal, Progress, Select, Skeleton } from "antd";
import { uploadStorageFile } from "../../api/client";
import { completeCompression, prepareCompressionUpload, readCompressionSource } from "../../api/files";
import type { FileRecordInfo } from "../../types/config";
import { compressManagedImage, readImageCompressionOptions, rememberImageCompressionOptions, type ImageCompressionOptions } from "../../utils/fileImageCompression";
import { formatFileSize } from "../../utils/fileRecords";

type Preview = Awaited<ReturnType<typeof compressManagedImage>> & {
  compressedUrl: string;
};
type Source = Awaited<ReturnType<typeof readCompressionSource>> & { originalUrl: string };

export default function FileCompressionModal({ file, onClose, onChanged }: {
  file: FileRecordInfo; onClose: () => void; onChanged: (replacement: FileRecordInfo) => void;
}) {
  const [preview, setPreview] = useState<Preview>();
  const [source, setSource] = useState<Source>();
  const [options, setOptions] = useState(readImageCompressionOptions);
  const [maxEdge, setMaxEdge] = useState<number>();
  const [allowStatic, setAllowStatic] = useState(false);
  const [previewing, setPreviewing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [progress, setProgress] = useState(0);
  const [loadError, setLoadError] = useState("");
  const [previewError, setPreviewError] = useState("");
  const [saveError, setSaveError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const uploadedSession = useRef<string>();

  useEffect(() => {
    const request = new AbortController();
    let url: string | undefined;
    setLoadError("");
    setSource(undefined);
    void readCompressionSource(file.id, request.signal).then(source => {
      if (request.signal.aborted) return;
      url = URL.createObjectURL(source.image);
      setMaxEdge(undefined);
      setAllowStatic(false);
      setSource({ ...source, originalUrl: url });
    }).catch(err => {
      if (!request.signal.aborted) setLoadError(err instanceof Error ? err.message : "读取原图失败");
    });
    return () => {
      request.abort();
      if (url) URL.revokeObjectURL(url);
    };
  }, [file.id, attempt]);

  useEffect(() => {
    setPreview(undefined);
    setPreviewError("");
    setSaveError("");
    uploadedSession.current = undefined;
    if (!source || (source.mayHaveMultipleFrames && !allowStatic)) {
      setPreviewing(false);
      return;
    }
    const request = new AbortController();
    let url: string | undefined;
    setPreviewing(true);
    const timer = window.setTimeout(() => {
      void compressManagedImage(source.image, options, source.maxBytes, maxEdge ?? source.maxEdge, request.signal)
        .then(output => {
          if (request.signal.aborted) return;
          url = URL.createObjectURL(output.file);
          setPreview({ ...output, compressedUrl: url });
        })
        .catch(err => {
          if (!request.signal.aborted) setPreviewError(err instanceof Error ? err.message : "图片压缩失败");
        })
        .finally(() => { if (!request.signal.aborted) setPreviewing(false); });
    }, 200);
    return () => {
      window.clearTimeout(timer);
      request.abort();
      if (url) URL.revokeObjectURL(url);
    };
  }, [source, options, maxEdge, allowStatic]);

  function updateOptions(next: ImageCompressionOptions) {
    setOptions(next);
    rememberImageCompressionOptions(next);
  }

  async function confirm() {
    if (!source || !preview || previewing || saving) return;
    setSaving(true);
    setSaveError("");
    try {
      if (!uploadedSession.current) {
        setProgress(0);
        const ticket = await prepareCompressionUpload(file.id, source.version, preview.file);
        if (!ticket.sessionId) throw new Error("上传会话不完整");
        await uploadStorageFile(preview.file, ticket, setProgress);
        uploadedSession.current = ticket.sessionId;
      }
      const replacement = await completeCompression(file.id, source.version, uploadedSession.current);
      onChanged(replacement);
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : "替换图片失败");
    } finally { setSaving(false); }
  }

  const describe = (dimensions: { width: number; height: number }, bytes: number) =>
    `${dimensions.width} × ${dimensions.height} · ${formatFileSize(bytes)}`;
  return <Modal open width={720} title="压缩并替换图片"
    onOk={() => void confirm()} okText="确认替换" cancelText="取消" onCancel={onClose}
    confirmLoading={saving} okButtonProps={{ disabled: !preview || previewing }} cancelButtonProps={{ disabled: saving }}
    closable={!saving} maskClosable={!saving} keyboard={!saving}>
    <div className="mb-4 flex flex-wrap gap-4" role="group" aria-label="压缩配置">
      <label className="grid gap-1">
        输出格式
        <Select aria-label="输出格式" value={options.mimeType} disabled={saving}
          options={[{ label: "WebP", value: "image/webp" }, { label: "JPEG", value: "image/jpeg" }]}
          onChange={mimeType => updateOptions({ ...options, mimeType })} />
      </label>
      <label className="grid gap-1">
        压缩质量
        <InputNumber aria-label="压缩质量" min={1} max={100} precision={0} value={options.quality}
          addonAfter="%" disabled={saving} onChange={quality => { if (quality !== null) updateOptions({ ...options, quality }); }} />
      </label>
      <label className="grid gap-1">
        长边上限
        <InputNumber aria-label="长边上限" min={1} max={source?.maxEdge} precision={0} value={maxEdge ?? source?.maxEdge}
          addonAfter="px" disabled={saving || !source} onChange={value => setMaxEdge(value ?? undefined)} />
      </label>
    </div>
    {(loadError || previewError || saveError) && <Alert className="!mb-3" type="error" showIcon
      message={loadError || previewError || saveError}
      action={(loadError || saveError) && !saving && <Button size="small" onClick={() => setAttempt(value => value + 1)}>重新读取原图</Button>} />}
    {source?.mayHaveMultipleFrames && <Alert className="!mb-3" type="warning" showIcon
      message={<Checkbox checked={allowStatic} disabled={saving} onChange={event => setAllowStatic(event.target.checked)}>
        此图片可能包含动画或多帧，同意转为静态图
      </Checkbox>} />}
    {!source && !loadError && <Skeleton active />}
    {source && <>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
        <section>
          <h3>原图</h3>
          <p>{preview ? describe(preview.originalSize, source.image.size) : formatFileSize(source.image.size)}</p>
          <Image src={source.originalUrl} alt="原图" width="100%" style={{ objectFit: "contain", maxHeight: 216 }} />
        </section>
        <section>
          <h3>压缩后</h3>
          {previewing && <Skeleton active />}
          {preview && <>
            <p>{describe(preview.newSize, preview.file.size)} · 节省 {formatFileSize(source.image.size - preview.file.size)}</p>
            <Image src={preview.compressedUrl} alt="压缩后图片" width="100%" style={{ objectFit: "contain", maxHeight: 216 }} />
          </>}
        </section>
      </div>
      {saving && <Progress percent={progress} status="active" />}
    </>}
  </Modal>;
}
