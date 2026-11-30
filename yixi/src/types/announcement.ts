import type { ActionBinding } from "@/action/protocol";

export type AnnouncementAction = ActionBinding | null;

export type AnnouncementBlock =
  | { type: "text"; text: string; bold?: boolean; color?: string; italic?: boolean }
  | { type: "image"; fileId: string; alt: string; url?: string }
  | { type: "highlight"; color: string; text: string; action: AnnouncementAction; actionLabel?: string };

export type AnnouncementContent = {
  schemaVersion: 2;
  blocks: AnnouncementBlock[];
};

export type Announcement = {
  id: string;
  content: AnnouncementContent;
  time: string;
  publisher: string;
  confirmText: string;
  showEveryTime?: boolean;
  showGotoButton: boolean;
  gotoAction?: ActionBinding | null;
  waitSeconds?: number;
  enabled: boolean;
};
