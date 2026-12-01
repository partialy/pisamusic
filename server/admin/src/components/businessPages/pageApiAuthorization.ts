import type { BusinessApiManifestItem, ProxyEndpoint, ProxyPolicy } from "../../api/h5ApiProxy";
import type { H5PageApiCall, H5PageManifestItem } from "../../types/businessPages";

export const apiCallKey = (item: Pick<ProxyEndpoint, "method" | "path">) => item.method + " " + item.path;

export type AggregatedPageApiCall = H5PageApiCall & {
  pageTitles: string[];
};

export type PageApiAuthorizationRow = {
  call: H5PageApiCall;
  catalog?: BusinessApiManifestItem;
  status: "granted" | "missing" | "disabled" | "extend" | "manual";
  reason?: string;
  next?: ProxyEndpoint;
};

type Query = Record<string, string[]>;
function sameKeys(a: Query, b: Query): boolean {
  return Object.keys(a).length === Object.keys(b).length && Object.keys(a).every(key => Object.hasOwn(b, key));
}
function covers(allowed: Query, required: Query): boolean {
  return sameKeys(allowed, required) &&
    Object.entries(required).every(([key, values]) => values.every(value => allowed[key].includes(value)));
}
function mergeQuery(a: Query, b: Query): Query {
  return Object.fromEntries(Object.entries(a).map(([key, values]) => [key, [...new Set([...values, ...b[key]])]]));
}

/** 校验当前展示域名是否允许快捷放开（开发模式允许 HTTP/HTTPS，正式模式仅允许已保存的 HTTPS 业务域名）。 */
export function canAuthorizeBusinessOrigin(origin: string, savedDomain: string, allowHttpOrigin?: boolean): boolean {
  try {
    const parsedOrigin = new URL(origin);
    if (parsedOrigin.origin !== origin) return false;
    const protocolOk = parsedOrigin.protocol === "https:" || (Boolean(allowHttpOrigin) && parsedOrigin.protocol === "http:");
    if (!protocolOk) return false;
    if (savedDomain) {
      return new URL(savedDomain).origin === origin;
    }
    return Boolean(allowHttpOrigin);
  } catch {
    return false;
  }
}

/** 汇总全部 H5 页面与顶层声明的接口，去重并合并同路径的固定查询参数白名单。 */
export function collectManifestApiCalls(
  pages: H5PageManifestItem[],
  topLevelCalls?: H5PageApiCall[],
): AggregatedPageApiCall[] | undefined {
  const hasAnyDeclaration = topLevelCalls !== undefined || pages.some(page => page.apiCalls !== undefined);
  if (!hasAnyDeclaration) return undefined;

  const merged = new Map<string, AggregatedPageApiCall>();
  const appendCall = (call: H5PageApiCall, pageTitle?: string) => {
    const key = apiCallKey(call);
    const existing = merged.get(key);
    if (!existing) {
      merged.set(key, {
        method: call.method,
        path: call.path,
        ...(call.query
          ? {
              query: Object.fromEntries(
                Object.entries(call.query).map(([k, values]) => [k, [...new Set(values)]]),
              ),
            }
          : {}),
        pageTitles: pageTitle ? [pageTitle] : [],
      });
      return;
    }
    if (pageTitle && !existing.pageTitles.includes(pageTitle)) {
      existing.pageTitles.push(pageTitle);
    }
    if (call.query) {
      const nextQuery: Query = { ...(existing.query ?? {}) };
      for (const [k, values] of Object.entries(call.query)) {
        nextQuery[k] = [...new Set([...(nextQuery[k] ?? []), ...values])];
      }
      existing.query = nextQuery;
    }
  };

  for (const page of pages) {
    for (const call of page.apiCalls ?? []) {
      appendCall(call, page.title);
    }
  }
  for (const call of topLevelCalls ?? []) {
    appendCall(call);
  }

  return [...merged.values()];
}

export function inspectPageApiAuthorization(calls: H5PageApiCall[], manifest: BusinessApiManifestItem[],
  policy: ProxyPolicy, origin: string): PageApiAuthorizationRow[] {
  const existing = policy.rules.find(rule => rule.origin === origin)?.endpoints ?? [];
  return calls.map(call => {
    const catalog = manifest.find(item => apiCallKey(item) === apiCallKey(call));
    const current = existing.find(item => apiCallKey(item) === apiCallKey(call));
    // 页面清单来自部署域名，只声明依赖；快捷授权必须有可信 Server 清单作为依据。
    if (!catalog) return { call, status: "manual", reason: "未登记服务端接口，请手动配置" };
    const manual = (reason: string): PageApiAuthorizationRow => ({ call, catalog, status: "manual", reason });
    if (catalog.query && call.query && !covers(catalog.query, call.query)) return manual("页面查询参数超出服务端推荐范围");
    const requiredQuery = call.query ?? catalog.query;
    if (!current) return {
      call, catalog, status: "missing",
      next: { method: catalog.method, path: catalog.path, auth: catalog.auth, enabled: true,
        description: catalog.description, ...(requiredQuery ? { query: structuredClone(requiredQuery) } : {}) },
    };
    if (current.auth !== catalog.auth) return manual("已有规则鉴权模式不同，请在请求代理中确认");
    let query = current.query;
    let extend = false;
    if (query) {
      if (!requiredQuery || !sameKeys(query, requiredQuery)) return manual("已有查询参数限制不同，请手动确认");
      if (!covers(query, requiredQuery)) {
        query = mergeQuery(query, requiredQuery);
        extend = true;
      }
    }
    if (extend || !current.enabled) return {
      call, catalog, status: extend ? "extend" : "disabled",
      next: { ...current, enabled: true, ...(query ? { query } : {}) },
    };
    return { call, catalog, status: "granted" };
  });
}

export function applyPageApiAuthorization(policy: ProxyPolicy, origin: string, rows: PageApiAuthorizationRow[]): ProxyPolicy {
  const changes = rows.flatMap(row => row.next ? [row.next] : []);
  if (!changes.length) return policy;
  const rules = structuredClone(policy.rules);
  let rule = rules.find(item => item.origin === origin);
  if (!rule) {
    if (rules.length >= 32) throw new Error("业务域名数量已达上限");
    rule = { origin, enabled: true, endpoints: [] };
    rules.push(rule);
  }
  for (const endpoint of changes) {
    const index = rule.endpoints.findIndex(item => apiCallKey(item) === apiCallKey(endpoint));
    if (index === -1) rule.endpoints.push(endpoint);
    else rule.endpoints[index] = endpoint;
  }
  if (rule.endpoints.length > 100) throw new Error("该业务域名的接口规则数量超过上限");
  // 不改变全局开关、现有域名开关或其他页面的授权规则。
  return { ...policy, rules };
}
