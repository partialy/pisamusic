export const UNKNOWN_ERROR_MESSAGE = "发生未知错误，请前往设置-高级设置上报！";

const ipcPrefix = /^Error invoking remote method\s+(?:'[^']*'|"[^"]*"|`[^`]*`)\s*:\s*/i;
const errorPrefix = /^Error(?:\s*:\s*|$)/i;
const technicalError = /^(?:No handler registered\b|An object could not be cloned\b|The render frame was disposed\b|(?:Type|Reference|Syntax|Range|Sqlite)Error\b|(?:ERR_[A-Z_]+|ENOENT|EACCES|EPERM|ECONNRESET|ETIMEDOUT):|fetch failed$|server request failed$|gateway request failed(?::\s*\d+)?$|\[object Object\]$|undefined$|null$)/i;

function readableMessage(value: unknown): string {
  if (typeof value !== "string") return "";
  let message = value.trim();
  while (message && (ipcPrefix.test(message) || errorPrefix.test(message))) {
    message = message.replace(ipcPrefix, "").replace(errorPrefix, "").trim();
  }
  if (technicalError.test(message) || /^Error invoking remote method\b/i.test(message)) return "";
  return message;
}

/** 只在界面读取错误文案，日志继续记录原始错误。 */
export function getUserErrorMessage(error: unknown): string {
  if (error && typeof error === "object") {
    const { msg, message, name } = error as { msg?: unknown; message?: unknown; name?: unknown };
    const text = typeof name === "string" && technicalError.test(name) ? "" : readableMessage(message);
    return readableMessage(msg) || text || UNKNOWN_ERROR_MESSAGE;
  }
  return readableMessage(error) || UNKNOWN_ERROR_MESSAGE;
}
