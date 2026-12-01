import { songPlaybackTables } from "./mysql/songPlayback";
export const SONG_PLAYBACK_SQL = songPlaybackTables.map(table =>
  "CREATE TABLE IF NOT EXISTS " + table.name + " (\n" +
  [...table.columns.map(c => c.name + " " + c.sqliteType + " NOT NULL"), "PRIMARY KEY (" + table.primaryKey.join(",") + ")"].join(",\n") + "\n);"
).join("\n") + "\nCREATE INDEX IF NOT EXISTS idx_playback_reservation_device ON song_playback_reservations(device_kind,device_id,expires_at);\n";
