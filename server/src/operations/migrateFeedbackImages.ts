import "dotenv/config";
import { DatabaseSync } from "node:sqlite";
import { initializeDatabase } from "../db/appDb";
import { readDatabaseConfig } from "../db/core/config";
import { createDatabase } from "../db/core/createDatabase";
import { SqliteClient } from "../db/core/sqliteClient";
import { migrateLegacyFeedbackImages } from "./feedbackImageMigration";

async function main(args: string[]) {
  if (args.length && (args.length !== 1 || args[0] !== "--apply")) {
    throw new Error("用法：node dist/operations/migrateFeedbackImages.js [--apply]");
  }
  const apply = args.length === 1;
  const config = readDatabaseConfig();
  const db = apply ? await initializeDatabase() : config.type === "SQLITE"
    ? new SqliteClient(new DatabaseSync(config.path, { readOnly: true }))
    : await createDatabase(config);
  try {
    const report = await migrateLegacyFeedbackImages(apply, db);
    console.log(JSON.stringify({ apply, ...report }));
    if (report.errors) process.exitCode = 1;
  } finally {
    await db.close();
  }
}

void main(process.argv.slice(2)).catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error);
  process.exitCode = 1;
});
