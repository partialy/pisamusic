import type { DbTransaction } from "../core/types";

const DOWNLOAD_RECORD_COLUMNS = `
    id TEXT PRIMARY KEY,
    domain TEXT NOT NULL DEFAULT '',
    download_day TEXT NOT NULL,
    platform TEXT NOT NULL CHECK (platform IN ('android', 'desktop', 'ios', 'mac')),
    version TEXT NOT NULL DEFAULT '',
    file_record_id TEXT,
    ip_address TEXT NOT NULL DEFAULT '',
    referrer TEXT NOT NULL DEFAULT '',
    user_agent TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL`;

const DOWNLOAD_RECORD_INDEXES = [
  "CREATE INDEX IF NOT EXISTS idx_download_day_platform ON download_records (download_day, platform)",
  "CREATE INDEX IF NOT EXISTS idx_download_created ON download_records (created_at)",
  "CREATE INDEX IF NOT EXISTS idx_download_domain_day ON download_records (domain, download_day)",
];

export const WEBSITE_DOWNLOAD_RECORDS_SQL = [
  `CREATE TABLE IF NOT EXISTS download_records (${DOWNLOAD_RECORD_COLUMNS})`,
  ...DOWNLOAD_RECORD_INDEXES,
].join(";\n") + ";";

export async function upgradeSqliteWebsiteDownloadPlatforms(tx: DbTransaction): Promise<void> {
  const table = await tx.queryOne<{ sql: string }>("SELECT sql FROM sqlite_master WHERE type='table' AND name='download_records'");
  if (!table || table.sql.includes("'ios'")) return;

  const fields = "id, domain, download_day, platform, version, file_record_id, ip_address, referrer, user_agent, created_at";
  await tx.execute(`CREATE TABLE download_records_v56 (${DOWNLOAD_RECORD_COLUMNS})`);
  await tx.execute(`INSERT INTO download_records_v56 (${fields}) SELECT ${fields} FROM download_records`);
  await tx.execute("DROP TABLE download_records");
  await tx.execute("ALTER TABLE download_records_v56 RENAME TO download_records");
  for (const sql of DOWNLOAD_RECORD_INDEXES) await tx.execute(sql);
}
