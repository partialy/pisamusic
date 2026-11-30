import type { InternalAxiosRequestConfig } from "axios";
import { KGAPI, WYAPI } from "../webapi";

let i: DirectAPI;
class DirectAPI {
  public kg: KGAPI | null = null;
  public wy: WYAPI | null = null;

  constructor() {
    this.kg = new KGAPI({ baseURL: "https://gateway.partialy.cn/kg-service" });
    this.wy = new WYAPI({ baseURL: "https://gateway.partialy.cn/wy-service" });

    this.kg.getRequest().interceptors.request.use(interceptor);
    this.wy.getRequest().interceptors.request.use(interceptor);
  }

  static getInstanse() {
    if (i) return i;
    i = new DirectAPI();
    return i;
  }
}

export function interceptor(config: InternalAxiosRequestConfig) {
  config.headers["x-key"] = "partialy"
  config.params = { ...config.params, ...{ "x-key": "partialy" } };
  return config;
}

export default DirectAPI.getInstanse();

export type DirectApiEndpoints = {
  kgServer?: string;
  wyServer?: string;
};

export function applyDirectApiEndpoints(endpoints: DirectApiEndpoints) {
  const api = DirectAPI.getInstanse();
  if (endpoints.kgServer) api.kg?.setBaseURL(endpoints.kgServer);
  if (endpoints.wyServer) api.wy?.setBaseURL(endpoints.wyServer);
}
