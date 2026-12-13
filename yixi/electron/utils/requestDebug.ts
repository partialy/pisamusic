import { app } from "electron";

type DebugRequestInput = {
  scope: string;
  method: string;
  url: string;
  headers?: Record<string, unknown>;
  body?: unknown;
};

export function logDebugRequest(input: DebugRequestInput) {
  if (!isDevRuntime()) return;
  // The diagnostic failure event owns detailed headers, parameters and response.
  let origin = "", pathname = "";
  try { const url = new URL(input.url); origin = url.origin; pathname = url.pathname; } catch {}
  console.log("----- Electron Request Debug -----", {scope:input.scope,method:input.method,origin,pathname});
}

function isDevRuntime() {
  return process.env.NODE_ENV === "development" || !app.isPackaged;
}
