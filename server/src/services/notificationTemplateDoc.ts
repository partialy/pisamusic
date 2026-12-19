import { PmDocValidationError, validatePmDocForPreset, renderPmDocTemplate, type PmDoc } from "./pmDocService";
import type { NotificationTemplateVariable } from "./notificationTemplates";

type Vars = Readonly<Record<string, string | number>>;

function renderUri(uri: string, vars: Vars): string {
  return uri.replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (token, key: string, offset: number) => {
    // Variables are allowed only in query parameter values, never in the operation or parameter name.
    const prefix = uri.slice(0, offset);
    if (!/[?&][a-z][A-Za-z0-9_]*=[^&]*$/.test(prefix) || !Object.prototype.hasOwnProperty.call(vars, key)) {
      throw new PmDocValidationError("INVALID_ACTION", "动作模板变量无效：" + key);
    }
    return encodeURIComponent(String(vars[key])).replace(/[!'()*]/g, c => "%" + c.charCodeAt(0).toString(16).toUpperCase());
  });
}

function mapBindings(value: unknown, map: (uri: string) => string): unknown {
  if (Array.isArray(value)) return value.map(item => mapBindings(item, map));
  if (!value || typeof value !== "object") return value;
  return Object.fromEntries(Object.entries(value).map(([key, item]) => {
    if (key !== "binding" || !item || typeof item !== "object" || Array.isArray(item)) return [key, mapBindings(item, map)];
    const binding = item as Record<string, unknown>;
    const result = { ...binding };
    if (typeof result.default === "string") result.default = map(result.default);
    if (result.overrides && typeof result.overrides === "object" && !Array.isArray(result.overrides)) {
      result.overrides = Object.fromEntries(Object.entries(result.overrides).map(([platform, uri]) => [platform, typeof uri === "string" ? map(uri) : uri]));
    }
    return [key, result];
  }));
}

export function validateNotificationTemplate(raw: unknown, variables: NotificationTemplateVariable[]): PmDoc {
  const samples = Object.fromEntries(variables.map(v => [v.key, v.example]));
  const originals = new Map<string, string>();
  const substituted = mapBindings(raw, uri => {
    const rendered = renderUri(uri, samples);
    const previous = originals.get(rendered);
    if (previous !== undefined && previous !== uri) throw new PmDocValidationError("INVALID_ACTION", "动作模板变量存在歧义");
    originals.set(rendered, uri);
    return rendered;
  });
  const validated = validatePmDocForPreset(substituted, "notification");
  return mapBindings(validated, uri => originals.get(uri) ?? uri) as PmDoc;
}

export function parseNotificationTemplate(json: string, variables: NotificationTemplateVariable[]): PmDoc | null {
  try { return validateNotificationTemplate(JSON.parse(json), variables); }
  catch { return null; }
}

export function renderNotificationTemplate(doc: PmDoc, vars: Vars): PmDoc {
  return renderPmDocTemplate(mapBindings(doc, uri => renderUri(uri, vars)) as PmDoc, vars, "notification");
}
