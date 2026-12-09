import { describe, expect, it } from "vitest";
import { normalizeLegacyBusinessPageUrl } from "./businessPageUrl";

describe("旧业务页面链接兼容", () => {
  it.each([["redeem", "redeem"], ["quality", "quality"], ["faq", "docs"], ["checkin/history", "checkin/history"], ["quota", "quota"], ["quota-rules", "quota-rules"], ["boost", "boost"]])("转换 %s", (path, route) => {
    const url = new URL("https://pisamusic.partialy.cn/h5/" + path + "?theme=dark");
    normalizeLegacyBusinessPageUrl(url);
    expect(url.href).toBe("https://pisamusic.partialy.cn/h5/?theme=dark#/" + route);
  });
  it.each(["/h5/#/redeem", "/h5/custom", "/h5/assets/app.js", "/h5/redeem#/quality"])("保留已有或未知路径 %s", path => {
    const url = new URL(path, "https://pisamusic.partialy.cn");
    const original = url.href;
    normalizeLegacyBusinessPageUrl(url);
    expect(url.href).toBe(original);
  });
});
