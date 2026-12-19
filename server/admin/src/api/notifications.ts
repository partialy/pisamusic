import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
import type { PmDoc, PmDocCardTone } from "../shared/pmDoc/protocol";

export type NotificationCategory = "system" | "benefit" | "interaction";
export type NotificationTargetType = "users" | "vip" | "all";

export type NotificationTemplateVariable = {
  key: string;
  label: string;
  example: string;
};

export type AdminNotificationTemplate = {
  code: string;
  category: NotificationCategory;
  name: string;
  description: string;
  tone: PmDocCardTone;
  titleTemplate: string;
  bodyDoc: PmDoc;
  variables: NotificationTemplateVariable[];
  supports20028RetryAction?: boolean;
  retry20028ActionEnabled?: boolean;
  retry20028ActionLabel?: string;
  enabled: boolean;
  customized: boolean;
  updatedBy: string;
  updatedAt: number;
};

export type AdminNotificationCampaign = {
  id: string;
  title: string;
  category: NotificationCategory;
  tone: PmDocCardTone;
  bodyDoc: PmDoc | null;
  targetType: NotificationTargetType;
  targetCount: number;
  sentCount: number;
  status: string;
  operator: string;
  createdAt: number;
};

export type AdminNotificationRecord = {
  id: string;
  userId: string;
  username: string;
  nickname: string;
  email: string;
  category: NotificationCategory;
  templateCode: string | null;
  campaignId: string | null;
  title: string;
  summary: string;
  tone: PmDocCardTone;
  bodyDoc: PmDoc | null;
  read: boolean;
  readAt: number | null;
  createdAt: number;
};

export type SendNotificationPayload = {
  title: string;
  category: NotificationCategory;
  tone: PmDocCardTone;
  targetType: NotificationTargetType;
  userIds?: string[];
  bodyDoc: PmDoc;
};

async function request<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetchWithAuth("/api/admin/notifications" + path, options);
  const body = await parseJson<T>(response);
  if (!response.ok || !body.success || body.data == null) {
    throw new Error(body.msg || "通知中心请求失败");
  }
  return body.data;
}

export function fetchNotificationTemplates(): Promise<AdminNotificationTemplate[]> {
  return request<AdminNotificationTemplate[]>("/templates");
}

export function saveNotificationTemplate(
  code: string,
  payload: {
    titleTemplate: string;
    tone: PmDocCardTone;
    enabled: boolean;
    bodyDoc: PmDoc;
    retry20028ActionEnabled?: boolean;
    retry20028ActionLabel?: string;
  },
): Promise<AdminNotificationTemplate> {
  return request<AdminNotificationTemplate>(`/templates/${encodeURIComponent(code)}`, {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

export function setNotificationTemplateEnabled(
  code: string,
  enabled: boolean,
): Promise<AdminNotificationTemplate> {
  return request<AdminNotificationTemplate>(`/templates/${encodeURIComponent(code)}/enabled`, {
    method: "PATCH",
    body: JSON.stringify({ enabled }),
  });
}

export function resetNotificationTemplate(code: string): Promise<AdminNotificationTemplate> {
  return request<AdminNotificationTemplate>(`/templates/${encodeURIComponent(code)}/reset`, {
    method: "POST",
    body: JSON.stringify({}),
  });
}

export function sendNotificationCampaign(
  payload: SendNotificationPayload,
): Promise<AdminNotificationCampaign> {
  return request<AdminNotificationCampaign>("/send", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export function fetchNotificationCampaigns(params: {
  offset: number;
  limit: number;
  category?: NotificationCategory | "all";
}): Promise<PaginatedListData<AdminNotificationCampaign>> {
  const query = new URLSearchParams({
    offset: String(params.offset),
    limit: String(params.limit),
  });
  if (params.category && params.category !== "all") {
    query.set("category", params.category);
  }
  return request<PaginatedListData<AdminNotificationCampaign>>(`/campaigns?${query.toString()}`);
}

export function deleteNotificationCampaign(
  id: string,
): Promise<{ id: string; deletedNotifications: number }> {
  return request<{ id: string; deletedNotifications: number }>(
    `/campaigns/${encodeURIComponent(id)}`,
    { method: "DELETE" },
  );
}

export function fetchNotificationRecords(params: {
  offset: number;
  limit: number;
  category?: NotificationCategory | "all";
  readStatus?: "all" | "read" | "unread";
  keyword?: string;
}): Promise<PaginatedListData<AdminNotificationRecord>> {
  const query = new URLSearchParams({
    offset: String(params.offset),
    limit: String(params.limit),
  });
  if (params.category && params.category !== "all") {
    query.set("category", params.category);
  }
  if (params.readStatus && params.readStatus !== "all") {
    query.set("readStatus", params.readStatus);
  }
  if (params.keyword?.trim()) {
    query.set("keyword", params.keyword.trim());
  }
  return request<PaginatedListData<AdminNotificationRecord>>(`/records?${query.toString()}`);
}

export function deleteNotificationRecord(id: string): Promise<{ id: string }> {
  return request<{ id: string }>(`/records/${encodeURIComponent(id)}`, {
    method: "DELETE",
  });
}
