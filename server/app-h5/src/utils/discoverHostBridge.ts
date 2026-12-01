import type { HostBridge } from "./hostBridge";

export type DiscoverHostChannel = {
  postMessage: (message: string) => void;
  addEventListener: (type: "message", listener: (event: MessageEvent<string>) => void) => void;
};

export function createDiscoverHostBridge(channel: DiscoverHostChannel): HostBridge {
  let sequence = 0;
  const pending = new Map<string, (payload: string) => void>();
  channel.addEventListener("message", (event) => {
    let message: { id?: string; payload?: string; event?: string };
    try { message = JSON.parse(event.data); } catch { return; }
    if (!message || typeof message !== "object") return;
    if (message.event === "pmAuthChanged") {
      window.dispatchEvent(new CustomEvent("pmAuthChanged"));
    } else if (message.id) {
      pending.get(message.id)?.(message.payload ?? "");
    }
  });

  function request(method: string, fields?: Record<string, string | undefined>, timeoutMs = 15_000): Promise<string> {
    const id = `discover_${++sequence}`;
    return new Promise((resolve, reject) => {
      const timer = window.setTimeout(() => {
        pending.delete(id);
        reject(new Error("宿主请求超时"));
      }, timeoutMs);
      pending.set(id, (payload) => {
        window.clearTimeout(timer);
        pending.delete(id);
        resolve(payload);
      });
      try {
        channel.postMessage(JSON.stringify({ id, method, ...fields }));
      } catch (error) {
        window.clearTimeout(timer);
        pending.delete(id);
        reject(error);
      }
    });
  }

  function notify(method: string) {
    channel.postMessage(JSON.stringify({ id: `discover_${++sequence}`, method }));
  }

  return {
    hasHeaderBar: () => true,
    verifyHostAccess: (nonce) => request("verifyHostAccess", { nonce }, 3_000),
    getUserProfile: () => request("getUserProfile"),
    fetchDownloadQuota: () => request("fetchDownloadQuota"),
    requestSystemApi: (_id, httpMethod, path, bodyJson) => request("requestSystemApi", { httpMethod, path, bodyJson }),
    navigateBack: () => notify("navigateBack"),
    close: () => notify("close"),
  };
}
