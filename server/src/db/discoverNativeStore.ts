import type { ActionBinding } from "../shared/pmAction/protocol";
import { getAppDb } from "./appDb";
import { serializeFileReferences, type FileRecordReference } from "./files/fileRecordStore";
import type { SidebarBadgeRule } from "./sidebarMenuStore";

export const DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD = 1 as const;

export const DISCOVER_MODULE_IDS = [
  "checkin_quota",
  "notice_strip",
  "admin_banner",
  "listening_digest",
  "listen_together",
  "service_grid",
  "hot_keywords",
  "new_songs",
  "faq_quick",
] as const;

export const DISCOVER_NOTICE_TONES = ["brand", "amber", "rose", "sky", "emerald", "violet"] as const;
export const DISCOVER_SEMANTIC_TONES = ["sky", "violet", "rose", "emerald", "amber"] as const;
export const DISCOVER_BANNER_BG_TYPES = ["gradient", "image"] as const;
export const DISCOVER_IMAGE_SLOTS = ["banner-bg", "banner-thumb"] as const;

export type DiscoverModuleId = (typeof DISCOVER_MODULE_IDS)[number];
export type DiscoverNoticeTone = (typeof DISCOVER_NOTICE_TONES)[number];
export type DiscoverSemanticTone = (typeof DISCOVER_SEMANTIC_TONES)[number];
export type DiscoverBannerBgType = (typeof DISCOVER_BANNER_BG_TYPES)[number];
export type DiscoverImageSlot = (typeof DISCOVER_IMAGE_SLOTS)[number];

export type DiscoverNativeModuleConfig = {
  id: DiscoverModuleId;
  enabled: boolean;
  sortOrder: number;
};

export type DiscoverNoticeItem = {
  id: string;
  sourceAnnouncementId: string | null;
  badge: string;
  tone: DiscoverNoticeTone;
  title: string;
  action: ActionBinding;
};

export type DiscoverBannerItemStored = {
  id: string;
  capsule: string;
  title: string;
  subtitle: string;
  bgType: DiscoverBannerBgType;
  bgGradient: DiscoverSemanticTone;
  bgImageUrl: string;
  bgImageFileId: string | null;
  thumbUrl: string;
  thumbFileId: string | null;
  sortOrder: number;
  action: ActionBinding;
};

export type DiscoverBannerConfigStored = {
  autoPlay: boolean;
  intervalMs: number;
  items: DiscoverBannerItemStored[];
};

export type DiscoverServiceEntryStored = {
  id: string;
  title: string;
  subtitle: string;
  tone: DiscoverSemanticTone;
  icon: string;
  badgeRule: SidebarBadgeRule;
  badgeVersion: number;
  action: ActionBinding;
};

export type DiscoverFaqItem = {
  id: string;
  sourceFaqId: string | null;
  question: string;
  answer: string;
};

export type DiscoverNativeStoredConfig = {
  schemaVersion: typeof DISCOVER_NATIVE_SCHEMA_VERSION_PAYLOAD;
  updatedAt: number;
  modules: DiscoverNativeModuleConfig[];
  notices: DiscoverNoticeItem[];
  banner: DiscoverBannerConfigStored;
  serviceEntries: DiscoverServiceEntryStored[];
  faqs: DiscoverFaqItem[];
  faqMoreAction: ActionBinding | null;
};

export type DiscoverNativeRow = {
  config_json: string;
  updated_at: number;
};

export type DiscoverImageUploadRow = {
  input_json: string;
  expires_at: number;
  file_id: string | null;
};

export async function readDiscoverNativeRow(): Promise<DiscoverNativeRow | undefined> {
  return (await getAppDb().queryOne(
    "SELECT config_json, updated_at FROM discover_native_config WHERE id = 1",
    [],
  )) as DiscoverNativeRow | undefined;
}

export async function saveDiscoverNativeConfig(
  input: Omit<DiscoverNativeStoredConfig, "updatedAt">,
): Promise<{ config: DiscoverNativeStoredConfig; removedFileIds: string[] }> {
  const db = getAppDb();
  return await db.transaction(async (tx) => {
    const now = Date.now();
    const prevRows = (await tx.query(
      "SELECT id FROM file_records WHERE usage_type = 'discover-image' AND status = 'uploaded' AND referenced_by <> '' AND referenced_by <> '[]'",
      [],
    )) as Array<{ id: string }>;
    const prevReferencedIds = new Set(prevRows.map((row) => row.id));

    await tx.execute(
      "UPDATE file_records SET referenced_by = '[]' WHERE usage_type = 'discover-image'",
      [],
    );

    const refsByFileId = new Map<string, FileRecordReference[]>();
    const collectRef = (fileId: string | null, refId: string) => {
      if (!fileId) return;
      const list = refsByFileId.get(fileId) ?? [];
      list.push({ type: "discover-image", id: refId });
      refsByFileId.set(fileId, list);
    };

    for (const item of input.banner.items) {
      collectRef(item.bgImageFileId, `banner:${item.id}:bg`);
      collectRef(item.thumbFileId, `banner:${item.id}:thumb`);
    }

    for (const [fileId, refs] of refsByFileId.entries()) {
      await tx.execute("UPDATE file_records SET referenced_by = ? WHERE id = ?", [
        serializeFileReferences(refs),
        fileId,
      ]);
    }

    const payloadJson = JSON.stringify(input);
    const sql =
      tx.dialect === "mysql"
        ? "INSERT INTO discover_native_config(id, config_json, updated_at) VALUES (1, ?, ?) ON DUPLICATE KEY UPDATE config_json=VALUES(config_json), updated_at=VALUES(updated_at)"
        : "INSERT INTO discover_native_config(id, config_json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET config_json=excluded.config_json, updated_at=excluded.updated_at";
    await tx.execute(sql, [payloadJson, now]);

    const removedFileIds = [...prevReferencedIds].filter((id) => !refsByFileId.has(id));
    return {
      config: {
        ...input,
        updatedAt: now,
      },
      removedFileIds,
    };
  });
}

export async function rememberDiscoverImageUpload(
  key: string,
  input: unknown,
  expiresAt: number,
): Promise<void> {
  const db = getAppDb();
  await db.execute(
    "DELETE FROM discover_image_uploads WHERE expires_at < ? AND file_id IS NULL",
    [Date.now()],
  );
  await db.execute(
    "INSERT INTO discover_image_uploads(object_key, input_json, expires_at) VALUES (?, ?, ?)",
    [key, JSON.stringify(input), expiresAt],
  );
}

export async function readDiscoverImageUpload(key: string): Promise<DiscoverImageUploadRow | undefined> {
  return (await getAppDb().queryOne(
    "SELECT input_json, expires_at, file_id FROM discover_image_uploads WHERE object_key = ?",
    [key],
  )) as DiscoverImageUploadRow | undefined;
}

export async function completeDiscoverImageUpload(key: string, fileId: string): Promise<void> {
  await getAppDb().execute("UPDATE discover_image_uploads SET file_id = ? WHERE object_key = ?", [
    fileId,
    key,
  ]);
}
