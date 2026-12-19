import { createContext } from "react";
export type ActionTemplateVariable = { key: string; label: string; example: string };
export const ActionTemplateContext = createContext<ActionTemplateVariable[]>([]);
export function sampleUri(uri: string, vars: ActionTemplateVariable[]): string {
  return uri.replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (token, key) => {
    const v = vars.find(x => x.key === key);
    return v ? encodeURIComponent(v.example).replace(/[!'()*]/g, c => "%" + c.charCodeAt(0).toString(16).toUpperCase()) : token;
  });
}
