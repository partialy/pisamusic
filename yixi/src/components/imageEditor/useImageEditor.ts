import { shallowRef } from "vue";

export interface PmImageEditorRequest {
  files: File[];
  initialIndex?: number;
  maxCount?: number;
  allowAdd?: boolean;
  allowOriginalToggle?: boolean;
  initialSendOriginal?: boolean;
  confirmText?: string;
  enableCrop?: boolean;
  enableDoodle?: boolean;
  enableMosaic?: boolean;
  accept?: string;
}

export interface PmEditedImageResultItem {
  sourceFile: File;
  file: File;
  edited: boolean;
  width: number;
  height: number;
}

export interface PmImageEditorResult {
  items: PmEditedImageResultItem[];
  sendOriginal: boolean;
}

interface ActiveEditorSession {
  request: Required<
    Pick<
      PmImageEditorRequest,
      | "files"
      | "initialIndex"
      | "maxCount"
      | "allowAdd"
      | "allowOriginalToggle"
      | "initialSendOriginal"
      | "confirmText"
      | "enableCrop"
      | "enableDoodle"
      | "enableMosaic"
      | "accept"
    >
  >;
  resolve: (result: PmImageEditorResult | null) => void;
}

const activeSession = shallowRef<ActiveEditorSession | null>(null);

export function useImageEditorHost() {
  function settle(result: PmImageEditorResult | null) {
    const current = activeSession.value;
    activeSession.value = null;
    current?.resolve(result);
  }
  return { activeSession, settle };
}

/**
 * 通用图片预览与编辑弹窗调用入口（零业务耦合，可供 IM / 反馈 / 头像 / 封面 / 壁纸统一复用）。
 */
export function openImageEditor(request: PmImageEditorRequest): Promise<PmImageEditorResult | null> {
  const validFiles = request.files.filter((f) => f && f.size > 0);
  if (!validFiles.length) return Promise.resolve(null);
  if (activeSession.value) {
    activeSession.value.resolve(null);
    activeSession.value = null;
  }
  const maxCount = Math.max(1, request.maxCount ?? 9);
  const sliced = validFiles.slice(0, maxCount);
  return new Promise<PmImageEditorResult | null>((resolve) => {
    activeSession.value = {
      request: {
        files: sliced,
        initialIndex: Math.min(sliced.length - 1, Math.max(0, request.initialIndex ?? 0)),
        maxCount,
        allowAdd: request.allowAdd ?? (maxCount > 1),
        allowOriginalToggle: request.allowOriginalToggle ?? false,
        initialSendOriginal: request.initialSendOriginal ?? false,
        confirmText: request.confirmText?.trim() || "完成",
        enableCrop: request.enableCrop ?? true,
        enableDoodle: request.enableDoodle ?? true,
        enableMosaic: request.enableMosaic ?? true,
        accept: request.accept || "image/*",
      },
      resolve,
    };
  });
}

/**
 * 触发原生文件选择器挑选本地图片，用户取消时安全返回空数组。
 */
export function pickLocalImageFiles(options: { accept?: string; multiple?: boolean } = {}): Promise<File[]> {
  return new Promise<File[]>((resolve) => {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = options.accept || "image/*";
    input.multiple = Boolean(options.multiple);
    input.style.display = "none";
    let settled = false;
    const finish = (files: File[]) => {
      if (settled) return;
      settled = true;
      window.removeEventListener("focus", handleWindowFocus);
      input.remove();
      resolve(files);
    };
    const handleWindowFocus = () => {
      setTimeout(() => {
        if (!settled) finish(Array.from(input.files ?? []));
      }, 320);
    };
    input.addEventListener("change", () => finish(Array.from(input.files ?? [])), { once: true });
    input.addEventListener("cancel", () => finish([]), { once: true });
    document.body.appendChild(input);
    window.addEventListener("focus", handleWindowFocus, { once: true });
    input.click();
  });
}

export async function pickAndEditImages(
  options: Omit<PmImageEditorRequest, "files"> & { multiple?: boolean } = {},
): Promise<PmImageEditorResult | null> {
  const files = await pickLocalImageFiles({
    accept: options.accept || "image/*",
    multiple: options.multiple ?? ((options.maxCount ?? 1) > 1),
  });
  if (!files.length) return null;
  return openImageEditor({
    ...options,
    files,
  });
}
