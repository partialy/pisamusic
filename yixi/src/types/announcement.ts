import type { ActionBinding } from "@/action/protocol";
import type { PmDoc } from "@/shared/pmDoc/protocol";

export type AnnouncementAction = ActionBinding | null;
export type AnnouncementContent = PmDoc;

export type Announcement = {
  id: string;
  content: PmDoc;
  time: string;
  publisher: string;
  confirmText: string;
  showEveryTime?: boolean;
  showGotoButton: boolean;
  gotoAction?: ActionBinding | null;
  waitSeconds?: number;
  enabled: boolean;
};
