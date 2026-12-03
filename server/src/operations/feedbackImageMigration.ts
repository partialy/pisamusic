import { lstat, readdir, readFile, realpath, unlink } from "node:fs/promises";
import path from "node:path";
import { configManager } from "../config/configManager";
import { getAppDb } from "../db/appDb";
import { addFileReference, createFileRecord, readFileRecordById } from "../db/files/fileRecordStore";
import { FEEDBACK_IMAGE_PATH, legacyFeedbackImageId } from "../services/feedbackImageService";
import { putStorageBuffer, storageProvider, storageTarget } from "../services/storage/objectStorage";
import { readImageInfo, readPublicObjectBytes } from "../services/storage/publicImages";

type LegacyRow = { id: number; feedback_id: string; image_path: string; user_id: string | null };
const MAX_LEGACY_IMAGE_BYTES = 20 * 1024 * 1024;

function imageName(imagePath: string) {
  const relative = imagePath.replace(/\\/g, "/").replace(/^\/+/, "");
  return /^uploads\/feedback\/([^/]+)$/.exec(relative)?.[1];
}

async function resolveFeedbackDirectory() {
  const serverRoot = await realpath(process.cwd());
  const directory = path.join(serverRoot, "uploads", "feedback");
  try {
    const canonical = await realpath(directory);
    if (canonical !== directory) throw new Error("反馈目录指向外部路径，禁止迁移");
    return directory;
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return directory;
    throw error;
  }
}

async function sourceBytes(directory: string, fileName: string) {
  const fileNameOnDisk = path.join(directory, fileName);
  const details = await lstat(fileNameOnDisk);
  if (!details.isFile() || details.size < 1 || details.size > MAX_LEGACY_IMAGE_BYTES) {
    throw new Error("历史反馈图片不是普通文件或体积超限");
  }
  return readFile(fileNameOnDisk);
}

export async function migrateLegacyFeedbackImages(apply = false, db = getAppDb()) {
  const directory = await resolveFeedbackDirectory();
  if (apply) await configManager.initialize();
  const report = { candidates: 0, migrated: 0, recoveredLocal: 0, errors: 0 };
  const seen = new Set<string>();
  let cursor = 0;

  for (;;) {
    const rows: LegacyRow[] = await db.query<LegacyRow>(
      "SELECT i.id,i.feedback_id,i.image_path,f.user_id FROM feedback_images i JOIN feedback f ON f.id=i.feedback_id " +
      "WHERE i.id>? AND i.image_path NOT LIKE ? ORDER BY i.id LIMIT 100", [cursor, FEEDBACK_IMAGE_PATH + "%"]);
    if (!rows.length) break;
    for (const row of rows) {
      cursor = Number(row.id);
      const name = imageName(row.image_path);
      const id = name ? legacyFeedbackImageId(name) : null;
      if (!name || !id) continue;
      report.candidates++;
      seen.add(name);
      if (!apply) continue;
      try {
        const aliases = await db.query<{ id: number }>(
          "SELECT id FROM feedback_images WHERE image_path IN (?,?,?,?) LIMIT 2",
          [row.image_path, "uploads/feedback/" + name, "/uploads/feedback/" + name, FEEDBACK_IMAGE_PATH + id]);
        if (aliases.length !== 1) throw new Error("该文件被多条反馈引用");
        const data = await sourceBytes(directory, name);
        const { mimeType } = readImageInfo(data);
        if (!["image/jpeg", "image/png", "image/webp"].includes(mimeType)) throw new Error("历史图片类型不受支持");

        const stored = await readFileRecordById(id);
        let object = stored;
        if (!object) {
          const target = { ...storageTarget(storageProvider("small"), "public"), objectKey: "pisamusic/feedback/legacy/" + name };
          let stat;
          try { stat = await putStorageBuffer(target, mimeType, data); }
          catch (error) {
            if (!(await readPublicObjectBytes(target, data.length)).equals(data)) throw error;
          }
          if (!(await readPublicObjectBytes(target, data.length)).equals(data)) throw new Error("云端图片与本地不一致");
          object = await createFileRecord({
            ...target, id, usageType: "feedback-image", ownerType: row.user_id ? "user" : "system", ownerUserId: row.user_id,
            ownerSnapshot: { legacyFileName: name }, platform: "", version: "", assetType: "image",
            hash: stat?.hash ?? "", mimeType, fileSize: data.length, fileName: name, status: "pending",
          });
        }
        if (object.usageType !== "feedback-image" || object.ownerSnapshot.legacyFileName !== name || object.status === "deleted" ||
            !(await readPublicObjectBytes(object, data.length)).equals(data)) throw new Error("既有云端对象与本地不一致");

        await db.transaction(async tx => {
          const result = await tx.execute("UPDATE feedback_images SET image_path=? WHERE id=? AND image_path=?",
            [FEEDBACK_IMAGE_PATH + id, cursor, row.image_path]);
          if (!result.affectedRows) throw new Error("反馈附件已变化");
          await tx.execute("UPDATE file_records SET status='uploaded' WHERE id=? AND status='pending'", [id]);
          await addFileReference(tx, id, { type: "feedback", id: row.feedback_id });
        });
        await unlink(path.join(directory, name));
        report.migrated++;
      } catch (error) {
        report.errors++;
        console.error("[feedback migration] 附件 " + cursor + " 保留原件", error instanceof Error ? error.message : "迁移失败");
      }
    }
  }

  if (apply) {
    const files = await readdir(directory).catch(error => {
      if ((error as NodeJS.ErrnoException).code === "ENOENT") return [];
      throw error;
    });
    for (const name of files) {
      const id = legacyFeedbackImageId(name);
      if (!id || seen.has(name)) continue;
      const file = await readFileRecordById(id);
      if (file?.usageType !== "feedback-image" || file.status !== "uploaded" || file.ownerSnapshot.legacyFileName !== name) continue;
      try {
        const data = await sourceBytes(directory, name);
        if (!(await readPublicObjectBytes(file, data.length)).equals(data)) throw new Error("云端数据与本地不一致");
        await unlink(path.join(directory, name));
        report.recoveredLocal++;
      } catch (error) {
        report.errors++;
        console.error("[feedback migration] 已切换附件 " + id + " 保留原件", error instanceof Error ? error.message : "校验失败");
      }
    }
  }
  return report;
}
