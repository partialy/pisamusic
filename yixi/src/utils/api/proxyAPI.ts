import type { Song } from "@/types/song";
import { KWAPI } from "../webapi";
import { interceptor } from "./directAPI";

class ProxyAPI {
  kw: KWAPI | null = null;
  static instance: ProxyAPI | null = null;

  static getInstanse() {
    if (this.instance) return this.instance;
    this.instance = new ProxyAPI();
    return this.instance;
  }

  constructor() {
    this.kw = new KWAPI({
      baseURL: "https://gateway.partialy.cn/proxy-service/proxy/kw",
    });
    this.kw.getRequest().interceptors.request.use(interceptor);
  }
}
export const proxyAPI = ProxyAPI.getInstanse();

export type ProxyApiEndpoints = {
  kwProxy?: string;
};

export function applyProxyApiEndpoints(endpoints: ProxyApiEndpoints) {
  if (endpoints.kwProxy) proxyAPI.kw?.setBaseURL(endpoints.kwProxy);
}

export async function getUrlByProxy(song: Song) {
  try {
    switch (song.source) {
      case "kw":
        const wr = await proxyAPI.kw?.url({
          id: song.urlParam,
          quality: "standard",
        });
        return wr?.url || "";
      default:
        return "";
    }
  } catch (error: any) {
    window.$notification.error({
      title: "发生错误",
      content: "获取播放地址失败：" + error.message,
      duration: 1000,
    });
    return "";
  }
}
