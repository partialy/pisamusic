import { useEffect, useRef, useState } from "react";
import { message, Avatar, Button, Space } from "antd";
import { UserOutlined } from "@ant-design/icons";
import { fetchWithAuth, parseJson, uploadStorageFile, type UploadTokenResponse } from "../../api/client";

const endpoint = "/api/admin/users/default-avatar";

async function request<T>(path = "", body?: object): Promise<T> {
  const response = await fetchWithAuth(endpoint + path, body === undefined ? undefined : {
    method: "POST",
    body: JSON.stringify(body),
  });
  const result = await parseJson<T>(response);
  if (!response.ok || !result.success || result.data == null) {
    throw new Error(result.msg || "读取或更换默认头像失败");
  }
  return result.data;
}

async function requestAvatar(): Promise<string> {
  return (await request<{ avatarUrl: string }>()).avatarUrl;
}

async function uploadAvatar(file: File): Promise<string> {
  const token = await request<UploadTokenResponse>("/upload-token", {
    fileSize: file.size, mimeType: file.type,
  });
  await uploadStorageFile(file, token);
  return (await request<{ avatarUrl: string }>("/complete", { sessionId: token.sessionId })).avatarUrl;
}

async function prepareAvatar(file: File): Promise<File> {
  if (!["image/jpeg", "image/png", "image/webp"].includes(file.type) || file.size > 10 * 1024 * 1024) {
    throw new Error("请选择 10 MB 以内的 JPG、PNG 或 WebP 图片");
  }
  const bitmap = await createImageBitmap(file);
  try {
    const canvas = document.createElement("canvas");
    canvas.width = canvas.height = 512;
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("无法处理图片");
    ctx.fillStyle = "#ffffff";
    ctx.fillRect(0, 0, 512, 512);
    const side = Math.min(bitmap.width, bitmap.height);
    ctx.drawImage(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side, 0, 0, 512, 512);
    for (const quality of [0.92, 0.8, 0.65, 0.5]) {
      const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, "image/jpeg", quality));
      if (blob && blob.size <= 256 * 1024) return new File([blob], "default.jpg", { type: "image/jpeg" });
    }
    throw new Error("图片压缩失败，请选择其他图片");
  } finally {
    bitmap.close();
  }
}

export default function DefaultAvatarAction({ onChanged }: { onChanged: () => void }) {
  const input = useRef<HTMLInputElement>(null);
  const [avatarUrl, setAvatarUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [initialLoading, setInitialLoading] = useState(true);
  useEffect(() => {
    let active = true;
    void requestAvatar().then((url) => { if (active) setAvatarUrl(url); })
      .catch(() => { if (active) message.error("读取默认头像失败"); })
      .finally(() => { if (active) setInitialLoading(false); });
    return () => { active = false; };
  }, []);

  async function upload(file: File) {
    setBusy(true);
    try {
      const image = await prepareAvatar(file);
      setAvatarUrl(await uploadAvatar(image));
      message.success("默认头像已更换，自定义头像不受影响");
      onChanged();
    } catch (error) {
      message.error(error instanceof Error ? error.message : "更换默认头像失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Space size={8} align="center">
      <Avatar size={32} src={avatarUrl || undefined} icon={<UserOutlined />} alt="当前默认头像" />
      <input ref={input} type="file" accept="image/jpeg,image/png,image/webp" hidden onChange={(event) => {
        const file = event.target.files?.[0];
        event.target.value = "";
        if (file) void upload(file);
      }} />
      <Button loading={busy || initialLoading} onClick={() => input.current?.click()}>更换默认头像</Button>
    </Space>
  );
}
