import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

export type LyricFontRow = {
  id: string;
  name: string;
  author: string;
  license: string;
  description: string;
  preview_text: string;
  regular_file_id: string;
  regular_sha256: string;
  regular_size_bytes: number;
  regular_format: string;
  bold_file_id: string;
  bold_sha256: string;
  bold_size_bytes: number;
  bold_format: string;
  enabled: number;
  sort_order: number;
  created_at: number;
  updated_at: number;
};

const lock = (db: DbTransaction) => (db.dialect === "mysql" ? " FOR UPDATE" : "");

export type LyricFontSubmissionRow = { owner: string; fingerprint: string; font_id: string };

export function fontSubmissionRow(id: string, db: DbTransaction = getAppDb(), forUpdate = false) {
  return db.queryOne<LyricFontSubmissionRow>("SELECT owner, fingerprint, font_id FROM lyric_font_submissions WHERE id=?" + (forUpdate ? lock(db) : ""), [id]);
}

export async function reserveFontSubmission(tx: DbTransaction, id: string, owner: string, fingerprint: string) {
  const conflict = tx.dialect === "mysql" ? " ON DUPLICATE KEY UPDATE id=id" : " ON CONFLICT(id) DO NOTHING";
  await tx.execute("INSERT INTO lyric_font_submissions (id, owner, fingerprint, font_id) VALUES (?, ?, ?, '')" + conflict, [id, owner, fingerprint]);
  return fontSubmissionRow(id, tx, true);
}

export async function completeFontSubmission(tx: DbTransaction, id: string, fontId: string) {
  await tx.execute("UPDATE lyric_font_submissions SET font_id=? WHERE id=?", [fontId, id]);
}

export const fontRow = (id: string, db: DbTransaction = getAppDb(), forUpdate = false) =>
  db.queryOne<LyricFontRow>("SELECT * FROM lyric_fonts WHERE id=?" + (forUpdate ? lock(db) : ""), [id]);

export async function insertFont(tx: DbTransaction, row: Omit<LyricFontRow, "created_at" | "updated_at">) {
  const now = Date.now();
  await tx.execute(
    `INSERT INTO lyric_fonts(
      id, name, author, license, description, preview_text,
      regular_file_id, regular_sha256, regular_size_bytes, regular_format,
      bold_file_id, bold_sha256, bold_size_bytes, bold_format,
      enabled, sort_order, created_at, updated_at
    ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
    [
      row.id,
      row.name,
      row.author,
      row.license,
      row.description,
      row.preview_text,
      row.regular_file_id,
      row.regular_sha256,
      row.regular_size_bytes,
      row.regular_format,
      row.bold_file_id,
      row.bold_sha256,
      row.bold_size_bytes,
      row.bold_format,
      row.enabled,
      row.sort_order,
      now,
      now,
    ]
  );
  return fontRow(row.id, tx);
}

export async function updateFont(tx: DbTransaction, row: Omit<LyricFontRow, "created_at" | "updated_at">) {
  await tx.execute(
    `UPDATE lyric_fonts SET
      name=?, author=?, license=?, description=?, preview_text=?,
      regular_file_id=?, regular_sha256=?, regular_size_bytes=?, regular_format=?,
      bold_file_id=?, bold_sha256=?, bold_size_bytes=?, bold_format=?,
      enabled=?, sort_order=?, updated_at=?
     WHERE id=?`,
    [
      row.name,
      row.author,
      row.license,
      row.description,
      row.preview_text,
      row.regular_file_id,
      row.regular_sha256,
      row.regular_size_bytes,
      row.regular_format,
      row.bold_file_id,
      row.bold_sha256,
      row.bold_size_bytes,
      row.bold_format,
      row.enabled,
      row.sort_order,
      Date.now(),
      row.id,
    ]
  );
  return fontRow(row.id, tx);
}

export async function setFontEnabled(tx: DbTransaction, id: string, enabled: boolean) {
  await tx.execute("UPDATE lyric_fonts SET enabled=?, updated_at=? WHERE id=?", [enabled ? 1 : 0, Date.now(), id]);
  return fontRow(id, tx);
}

export async function deleteFontRow(tx: DbTransaction, id: string) {
  return (await tx.execute("DELETE FROM lyric_fonts WHERE id=?", [id])).affectedRows === 1;
}

export async function adminFonts(raw: Record<string, unknown>) {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(raw.offset, raw.limit);
  const where: string[] = [];
  const args: (string | number)[] = [];
  if (raw.enabled === "true" || raw.enabled === "false") {
    where.push("enabled=?");
    args.push(raw.enabled === "true" ? 1 : 0);
  }
  if (typeof raw.keyword === "string" && raw.keyword.trim()) {
    const escaped = "%" + raw.keyword.trim().toLowerCase().replace(/[!%_]/g, (s) => "!" + s) + "%";
    where.push(
      "(LOWER(id) LIKE ? ESCAPE '!' OR LOWER(name) LIKE ? ESCAPE '!' OR LOWER(author) LIKE ? ESCAPE '!' OR LOWER(license) LIKE ? ESCAPE '!')"
    );
    args.push(escaped, escaped, escaped, escaped);
  }
  const filter = where.length ? " WHERE " + where.join(" AND ") : "";
  const count = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM lyric_fonts" + filter, args);
  const rows = await db.query<LyricFontRow>(
    "SELECT * FROM lyric_fonts" + filter + " ORDER BY sort_order ASC, updated_at DESC, id ASC LIMIT ? OFFSET ?",
    [...args, limit, offset]
  );
  return buildPaginatedList(rows, count?.total, offset, limit);
}

export async function publishedFonts(raw: Record<string, unknown>) {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(raw.offset, raw.limit, { maxLimit: 100 });
  const count = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM lyric_fonts WHERE enabled=1");
  const rows = await db.query<LyricFontRow>(
    "SELECT * FROM lyric_fonts WHERE enabled=1 ORDER BY sort_order ASC, updated_at DESC, id ASC LIMIT ? OFFSET ?",
    [limit, offset]
  );
  return buildPaginatedList(rows, count?.total, offset, limit);
}
