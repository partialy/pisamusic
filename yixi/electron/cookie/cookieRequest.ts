import { signGatewayUrl } from "../system/gatewaySigner";
import { beginDiagnostic, captureSearchHttp } from "../clientLogs/capture";
import { diagnosticErrorDetails, isExplicitSearchFailure } from "../clientLogs/searchDetails";
import { getGatewaySignConfigCached } from "../system/systemClient";
import { decrypt } from "../system/encryption";
import { logDebugRequest } from "../utils/requestDebug";
import { UserCookieStore } from "./cookieStore";

export type CookieRequestResult<T = unknown> = {
  code: number;
  ok: boolean;
  data: T;
  raw: string;
  cookieHeaderForNextRequest: string;
};

export type SignedCookieGatewayOptions = {
  method?: "GET" | "POST";
  body?: unknown;
  cookie?: string;
  store?: UserCookieStore;
  bypassCache?: boolean;
  privateRequest?: boolean;
  credentialHeader?: "X-Music-Credential";
  rawBody?: Buffer;
  contentType?: string;
};

export async function requestSignedGatewayWithCookie<T>(
  rawUrl: string,
  options: SignedCookieGatewayOptions = {}
): Promise<CookieRequestResult<T>> {
  const method = options.method ?? "GET";
  const body = options.rawBody ?? (options.body === undefined ? "" : JSON.stringify(options.body));
  const currentCookie = options.cookie ?? options.store?.getHeader() ?? "";
  if(options.credentialHeader && !options.privateRequest) throw new Error("凭据请求必须使用私有网关通道");
  const signed = signGatewayUrl(method, rawUrl, body, await getGatewaySignConfigCached());
  const requestHeaders = {
    ...signed.headers,
    ...(body ? { "content-type": options.contentType || "application/json" } : {}),
    ...(options.privateRequest ? { "cache-control": "no-store" } : {}),
    ...(currentCookie ? { [options.credentialHeader || "Cookie"]: currentCookie } : {}),
    ...(options.bypassCache ? { "X-ApiCache-Bypass": "1" } : {}),
  };
  if (!options.privateRequest) logDebugRequest({
    scope: "gateway:cookie",
    method,
    url: rawUrl,
    headers: requestHeaders,
    body: options.body,
  });
  const path = new URL(rawUrl).pathname;
  const finish = beginDiagnostic("network_gateway");
  let status: number | undefined;
  let diagnosticResponse: unknown;
  let responseHeaders: Headers | undefined;
  try {
    const response = await fetch(signed.url, {
      method,
      headers: requestHeaders,
      body: typeof body === 'string' ? body || undefined : new Uint8Array(body),
      ...(options.bypassCache || options.privateRequest ? { cache: "no-store" as const } : {}),
      ...(options.privateRequest ? {redirect:'error' as const,signal:AbortSignal.timeout(options.rawBody?180000:30000)} : {}),
    });
    status = response.status;
    responseHeaders = response.headers;
    const raw = await response.text();
    diagnosticResponse = raw;
    const mergedCookie = mergeCookieHeaders(currentCookie, getSetCookieLines(response));
    if (!response.ok) {
      try { diagnosticResponse = parseGatewayResponseRaw(response, raw); } catch { diagnosticResponse = raw; }
      throw Object.assign(
        new Error(`${response.status} ${response.statusText || "gateway request failed"}${raw && !options.privateRequest ? `: ${raw}` : ""}`),
        { status: response.status },
      );
    }
    const data = parseGatewayResponseRaw<T>(response, raw);
    diagnosticResponse = data;
    const failed = isExplicitSearchFailure(data);
    finish(failed?"failed":"ok",{status,...captureSearchHttp(method,path,status,data),httpFailure:{url:rawUrl,method,headers:requestHeaders,body:options.body,responseHeaders,response:data,privateBody:options.privateRequest}});
    return {code:status,ok:response.ok,data,raw,cookieHeaderForNextRequest:mergedCookie};
  } catch (error) {
    finish("failed",{...diagnosticErrorDetails(error),status,...captureSearchHttp(method,path,status,diagnosticResponse,error),httpFailure:{url:rawUrl,method,headers:requestHeaders,body:options.body,responseHeaders,response:diagnosticResponse,privateBody:options.privateRequest}});
    throw error;
  }
}

export function buildUrl(
  baseUrl: string,
  pathname: string,
  params: Record<string, string | number | undefined | null>
) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(pathname.replace(/^\//, ""), normalizedBase);
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null) {
      url.searchParams.set(key, String(value));
    }
  });
  return url.toString();
}

function parseGatewayResponseRaw<T>(response: Response, raw: string): T {
  if (!raw) {
    return null as T;
  }

  const parsed = JSON.parse(raw) as T | { isEnc?: boolean; encData?: string };
  if (
    typeof parsed === "object" &&
    parsed !== null &&
    "isEnc" in parsed &&
    parsed.isEnc &&
    typeof parsed.encData === "string"
  ) {
    const respKey = response.headers.get("x-pm-random");
    if (!respKey) throw new Error("encrypted gateway response missing x-pm-random");
    return JSON.parse(decrypt(respKey, parsed.encData)) as T;
  }
  return parsed as T;
}

function mergeCookieHeaders(previous: string, setCookieLines: string[]) {
  const map = new Map<string, string>();
  mergeHeaderIntoMap(previous, map);
  setCookieLines.forEach((line) => {
    const firstPart = line.split(";")[0]?.trim() ?? "";
    const eq = firstPart.indexOf("=");
    if (eq <= 0) return;
    map.set(firstPart.slice(0, eq).trim(), firstPart.slice(eq + 1).trim());
  });
  return [...map.entries()].map(([key, value]) => `${key}=${value}`).join("; ");
}

function mergeHeaderIntoMap(header: string, map: Map<string, string>) {
  header.split(";").forEach((part) => {
    const trimmed = part.trim();
    if (!trimmed) return;
    const eq = trimmed.indexOf("=");
    if (eq <= 0) return;
    map.set(trimmed.slice(0, eq).trim(), trimmed.slice(eq + 1).trim());
  });
}

function getSetCookieLines(response: Response) {
  const headers = response.headers as Headers & {
    getSetCookie?: () => string[];
    raw?: () => Record<string, string[]>;
  };
  const explicit = headers.getSetCookie?.();
  if (explicit?.length) return explicit;
  const raw = headers.raw?.()["set-cookie"];
  if (raw?.length) return raw;
  const collapsed = response.headers.get("set-cookie");
  if (!collapsed) return [];
  return collapsed.split(/,(?=\s*[^;,=\s]+=[^;,]*)/).map((item) => item.trim());
}
