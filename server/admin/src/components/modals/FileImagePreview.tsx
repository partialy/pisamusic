import { useEffect, useState } from "react";
import { Alert, Button, Image, Skeleton } from "antd";
import { fetchWithAuth, parseJson } from "../../api/client";
import type { FileRecordInfo } from "../../types/config";

const IMAGE_MIME = /^image\/(?:avif|bmp|gif|jpeg|png|webp|x-icon|vnd\.microsoft\.icon)$/i;

export default function FileImagePreview({ file }: { file: FileRecordInfo }) {
  const eligible = file.status === "uploaded" && IMAGE_MIME.test(file.mimeType);
  const [url, setUrl] = useState("");
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!eligible) return;
    const controller = new AbortController();
    setUrl("");
    setError("");
    void (async () => {
      const response = await fetchWithAuth(`/api/admin/files/${encodeURIComponent(file.id)}/preview`, {
        signal: controller.signal,
      });
      const result = await parseJson<{ url: string }>(response);
      if (!response.ok || !result.data?.url) throw new Error(result.msg || "读取预览失败");
      if (!controller.signal.aborted) setUrl(result.data.url);
    })().catch((cause: unknown) => {
      if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : "读取预览失败");
    });
    return () => controller.abort();
  }, [attempt, eligible, file.id, file.provider, file.bucket]);

  if (!eligible) return null;
  return (
    <section aria-label="图片预览" style={{ marginBottom: 16 }}>
      {error ? (
        <Alert type="warning" showIcon message={error} action={
          <Button size="small" onClick={() => setAttempt((previous) => previous + 1)}>重试</Button>
        } />
      ) : url ? (
        <Image
          src={url}
          alt={file.fileName || "图片预览"}
          referrerPolicy="no-referrer"
          onError={() => setError("图片加载失败")}
          width="100%"
          preview={{ mask: "查看大图" }}
          style={{ display: "block", maxHeight: 320, objectFit: "contain" }}
        />
      ) : (
        <Skeleton.Image active style={{ width: 180, height: 120 }} />
      )}
    </section>
  );
}
