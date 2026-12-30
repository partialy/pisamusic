import type { App, ComponentPublicInstance } from "vue";
import { reportError } from "./errorReporter";
import { getUserErrorMessage } from "./userErrorMessage";

let windowHandlersInstalled = false;

function resolveVueComponentName(vm: ComponentPublicInstance | null): string | undefined {
  if (!vm) return undefined;
  const options = vm.$options as { name?: string; __name?: string; __file?: string } | undefined;
  return options?.name || options?.__name || options?.__file || undefined;
}

/**
 * 安装渲染进程全局异常捕获：
 * - Vue 组件/生命周期异常（app.config.errorHandler）
 * - 未捕获同步脚本异常（window error）
 * - 未捕获异步 Promise 拒绝（window unhandledrejection）
 * 统一以结构化 JSON（含完整堆栈、文件名、行号、路由、组件名）发送给主进程落盘与入库。
 */
export function installGlobalErrorCapture(app: App): void {
  app.config.errorHandler = (error, vm, info) => {
    console.error("Vue 全局错误:", error, info);
    window.$notification?.error({
      title: getUserErrorMessage(error),
      duration: 5000,
    });
    const component = resolveVueComponentName(vm);
    void reportError(
      error,
      {
        scope: "vue",
        info,
        component,
        status: error && typeof error === "object" && "status" in error ? (error as { status?: unknown }).status : undefined,
      },
      {
        event: "renderer_vue_error",
        component,
        vueInfo: info,
      },
    );
  };

  if (windowHandlersInstalled || typeof window === "undefined") return;
  windowHandlersInstalled = true;

  window.addEventListener("error", (event: ErrorEvent) => {
    // 忽略纯静态资源加载失败事件（如 img onerror 冒泡捕获不会走到这里，但保险过滤）
    if (!event.error && !event.message) return;
    const targetError = event.error ?? new Error(event.message || "Script error");
    void reportError(
      targetError,
      {
        scope: "window",
        filename: event.filename || undefined,
        lineno: event.lineno || undefined,
        colno: event.colno || undefined,
      },
      {
        event: "renderer_window_error",
        filename: event.filename || undefined,
        lineno: event.lineno || undefined,
        colno: event.colno || undefined,
      },
    );
  });

  window.addEventListener("unhandledrejection", (event: PromiseRejectionEvent) => {
    const reason = event.reason;
    void reportError(
      reason ?? new Error("Unhandled Promise rejection (empty reason)"),
      {
        scope: "unhandledrejection",
      },
      {
        event: "renderer_unhandled_rejection",
      },
    );
  });
}
