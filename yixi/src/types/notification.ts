import type { PmDoc } from "@/shared/pmDoc/protocol";

export type NotificationCategory = "system" | "benefit" | "interaction";

export type NotificationSummary = {
  unreadCount: number;
  latestAt: number | null;
};

export type NotificationListItem = {
  id: string;
  category: NotificationCategory;
  title: string;
  summary: string;
  tone: string;
  read: boolean;
  readAt: number | null;
  createdAt: number;
};

export type NotificationDetail = NotificationListItem & {
  templateCode: string | null;
  actionStatus?: "enabled" | "completed";
  actionLabel?: string | null;
  body: PmDoc;
};

export type NotificationListQuery = {
  offset?: number;
  limit?: number;
  category?: NotificationCategory | "all";
  unreadOnly?: boolean;
};

export type NotificationListResult = {
  list: NotificationListItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
  unreadCount: number;
};
