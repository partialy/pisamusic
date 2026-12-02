export type StorageUploadTicket = {
  provider?: "qiniu" | "r2";
  method?: "POST" | "PUT" | "MULTIPART";
  sessionId?: string;
  uploadUrl: string;
  uploadToken: string;
  key: string;
  headers?: Record<string, string>;
  partSize?: number;
  partCount?: number;
  expiresAt?: number;
};
