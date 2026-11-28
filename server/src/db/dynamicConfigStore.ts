import { getAppDb } from "./appDb";

export const DYNAMIC_CONFIG_TYPES = ["html", "string", "number", "url", "object_array", "string_array"] as const;
export type DynamicConfigType = (typeof DYNAMIC_CONFIG_TYPES)[number];

export function isDynamicConfigType(value: unknown): value is DynamicConfigType {
  return DYNAMIC_CONFIG_TYPES.some((type) => type === value);
}

export type DynamicConfigItem = {
  id: string;
  type: DynamicConfigType;
  content: string;
  createdAt: number;
  updatedAt: number;
};

type DynamicConfigRow = {
  id: string;
  type: string;
  content: string;
  created_at: number;
  updated_at: number;
};

function mapDynamicConfig(row: DynamicConfigRow): DynamicConfigItem {
  return {
    id: row.id,
    type: isDynamicConfigType(row.type) ? row.type : "string",
    content: row.content,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

export async function listDynamicConfigs(): Promise<DynamicConfigItem[]> {
  const db = getAppDb();
  const rows = (await db.query("SELECT id, type, content, created_at, updated_at FROM dynamic_configs ORDER BY updated_at DESC, id ASC", [])) as DynamicConfigRow[];
  return rows.map(mapDynamicConfig);
}

export async function readDynamicConfigById(id: string): Promise<DynamicConfigItem | null> {
  const db = getAppDb();
  const row = (await db.queryOne("SELECT id, type, content, created_at, updated_at FROM dynamic_configs WHERE id = ?", [id])) as DynamicConfigRow | undefined;
  return row ? mapDynamicConfig(row) : null;
}

export async function saveDynamicConfig(input: {
  id: string;
  type: DynamicConfigType;
  content: string;
}): Promise<DynamicConfigItem> {
  const db = getAppDb();
  const existing = (await readDynamicConfigById(input.id));
  const now = Date.now();
  (await db.execute(db.dialect === "mysql" ? "INSERT INTO dynamic_configs (id, type, content, created_at, updated_at)\n     VALUES (?, ?, ?, ?, ?)\n     ON DUPLICATE KEY UPDATE\n       type = VALUES(type),\n       content = VALUES(content),\n       updated_at = VALUES(updated_at)" : `INSERT INTO dynamic_configs (id, type, content, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?)
     ON CONFLICT(id) DO UPDATE SET
       type = excluded.type,
       content = excluded.content,
       updated_at = excluded.updated_at`, [input.id, input.type, input.content, existing?.createdAt ?? now, now]));
  const saved = (await readDynamicConfigById(input.id));
  if (!saved) {
    throw new Error("动态配置保存失败");
  }
  return saved;
}

export async function deleteDynamicConfig(id: string): Promise<boolean> {
  const db = getAppDb();
  const result = (await db.execute("DELETE FROM dynamic_configs WHERE id = ?", [id]));
  return result.affectedRows > 0;
}
