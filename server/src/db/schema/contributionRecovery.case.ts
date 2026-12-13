import assert from "node:assert/strict";
import test from "node:test";
import type { DbClient } from "../core/types";
import { contributionTables } from "./contributionSchema";
import { credentialAuthorizationTables } from "./credentialAuthorizationSchema";
import { playbackSourceTracesTable } from "./playbackSourceTracesSchema";
import { clientLogTables } from "./clientLogsSchema";
import { validateRecoveryTable } from "./runner";
import type { SchemaTable } from "./types";

function metadata(table: SchemaTable, { omit, wrongNullable, primaryKey }: {
  omit?: string;
  wrongNullable?: string;
  primaryKey?: string[];
} = {}): DbClient {
  const columns = table.columns.filter(column => column.name !== omit).map(column => ({
    name: column.name,
    type: column.type.toLowerCase().replace(/^bigint$/, "bigint(20)"),
    nullable: (column.name === wrongNullable ? !column.nullable : column.nullable) ? "YES" : "NO",
    extra: "",
  }));
  const definedIndexes = [...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+`([^`]+)`|KEY\s+`([^`]+)`)\s*\(([^)]+)\)/g)].flatMap(match =>
    [...match[4]!.matchAll(/`([^`]+)`/g)].map((field, i) => ({
      name: match[1] === "PRIMARY KEY" ? "PRIMARY" : match[2] ?? match[3],
      column: field[1], position: i + 1, nonUnique: /^(PRIMARY|UNIQUE)/.test(match[1]!) ? 0 : 1, prefix: null,
    })),
  );
  const indexes = primaryKey === undefined ? definedIndexes : [
    ...definedIndexes.filter(index => index.name !== "PRIMARY"),
    ...primaryKey.map((column, i) => ({ name: "PRIMARY", column, position: i + 1, nonUnique: 0, prefix: null })),
  ];
  return {
    query: async (sql: string) => {
      if (sql.includes("INFORMATION_SCHEMA.COLUMNS")) return columns;
      if (sql.includes("INFORMATION_SCHEMA.STATISTICS")) return indexes;
      throw new Error(`Unexpected query: ${sql}`);
    },
    queryOne: async () => ({ engine: "InnoDB" }),
  } as unknown as DbClient;
}

test("v31/v32/v33 recovery accepts both implicit and explicit nullable DDL", async () => {
  for (const table of [...contributionTables, playbackSourceTracesTable, ...clientLogTables]) {
    await validateRecoveryTable(metadata(table), table.name, table.createSql);
  }
});

test("recovery still refuses a missing column or incompatible nullability", async () => {
  const table = contributionTables.find(item => item.name === "music_credential_contributions")!;
  await assert.rejects(validateRecoveryTable(metadata(table, { omit: "valid_until" }), table.name, table.createSql), /字段集合不匹配/);
  await assert.rejects(validateRecoveryTable(metadata(table, { wrongNullable: "valid_until" }), table.name, table.createSql), /valid_until.*类型或约束不匹配/);
});

test("v43 recovery verifies the unquoted primary keys of both credential tables", async () => {
  for (const table of credentialAuthorizationTables) {
    await validateRecoveryTable(metadata(table, { primaryKey: ["id"] }), table.name, table.createSql);
    await assert.rejects(validateRecoveryTable(metadata(table, { primaryKey: [] }), table.name, table.createSql), /索引 PRIMARY 不匹配/);
    await assert.rejects(
      validateRecoveryTable(metadata(table, { primaryKey: ["user_id"] }), table.name, table.createSql),
      /索引 PRIMARY 不匹配/,
    );
  }
});
