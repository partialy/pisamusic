export type WebViewFailureKind = "network" | "http" | "timeout" | "crash" | "prepare";

export type WebViewFailureInfo = {
  kind: WebViewFailureKind;
  title: string;
  detail: string;
};

export function describeWebViewFailure(input: {
  kind?: WebViewFailureKind;
  errorCode?: number;
  errorDescription?: string;
  httpStatusCode?: number;
  message?: string;
}): WebViewFailureInfo {
  if (input.kind === "crash") {
    return {
      kind: "crash",
      title: "页面进程意外退出",
      detail: "网页渲染进程意外中断，请点击重试重新加载页面。",
    };
  }

  if (input.kind === "timeout") {
    return {
      kind: "timeout",
      title: "页面加载超时",
      detail: "网络连接响应较慢，请检查网络状况后点击重试。",
    };
  }

  if (typeof input.httpStatusCode === "number" && input.httpStatusCode >= 400) {
    const status = input.httpStatusCode;
    return {
      kind: "http",
      title: status >= 500 ? `服务暂时不可用（${status}）` : `页面无法访问（${status}）`,
      detail: status >= 500
        ? "服务器返回异常响应，请稍后点击重试。"
        : "当前页面地址可能已失效或无权访问，可尝试刷新或返回上一页。",
    };
  }

  if (typeof input.errorCode === "number") {
    const code = input.errorCode;
    if (code === -106) {
      return {
        kind: "network",
        title: "当前处于离线状态",
        detail: "未检测到可用网络连接，恢复联网后点击重试即可继续。",
      };
    }
    if (code === -105) {
      return {
        kind: "network",
        title: "无法解析服务器地址",
        detail: "DNS 解析失败，请检查网络或代理设置后重试。",
      };
    }
    if (code === -118 || code === -7) {
      return {
        kind: "timeout",
        title: "网络连接超时",
        detail: "连接服务器耗时过长，请确认网络畅通后重试。",
      };
    }
    if (code === -102 || code === -101 || code === -100 || code === -104) {
      return {
        kind: "network",
        title: "无法连接到服务器",
        detail: "连接被拒绝或中断，请稍后点击重试。",
      };
    }
    if (code <= -200 && code >= -299) {
      return {
        kind: "network",
        title: "安全连接校验失败",
        detail: "HTTPS 证书验证未通过，请检查系统时间或网络环境。",
      };
    }
    const desc = input.errorDescription?.trim();
    return {
      kind: "network",
      title: "页面加载失败",
      detail: desc ? `加载遇到网络异常（${desc}），请点击重试。` : "页面暂时无法打开，请检查网络后重试。",
    };
  }

  const fallback = input.message?.trim();
  return {
    kind: input.kind ?? "prepare",
    title: "页面暂时无法打开",
    detail: fallback || "请检查网络连接或服务端配置后点击重试。",
  };
}
