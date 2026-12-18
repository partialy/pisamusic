const assert = require("node:assert/strict");
const { MYSQL_TABLES, MYSQL_ARCHIVE_TABLES } = require("../dist/db/schema/runner");

const tables = [...MYSQL_TABLES, ...MYSQL_ARCHIVE_TABLES];
const names = new Set();
let checkedIndexes = 0;

for (const table of tables) {
  assert(!names.has(table.name), `重复数据表：${table.name}`);
  names.add(table.name);
  assert(table.createSql.startsWith("CREATE TABLE "), `缺少建表语句：${table.name}`);
  assert(/ENGINE=InnoDB/.test(table.createSql), `未使用 InnoDB：${table.name}`);
  assert(/ROW_FORMAT=DYNAMIC/.test(table.createSql), `未启用 DYNAMIC：${table.name}`);

  if (!table.columns) continue; // 归档表仅包含固定存储列，无动态业务索引
  const columns = new Map(table.columns.map(col => [col.name, col]));
  const indexNames = new Set();
  const declarations = [...table.createSql.matchAll(/(?:\(|,)\s*(PRIMARY KEY|UNIQUE KEY|KEY)\b\s*(?:`([^`]+)`\s*)?\(/g)];
  for (const [, kind, name] of declarations) {
    const index = kind === "PRIMARY KEY" ? "PRIMARY" : name;
    assert(index, `索引缺少名称：${table.name}`);
    assert(!indexNames.has(index), `重复索引名：${table.name}.${index}`);
    indexNames.add(index);
  }
  const definitions = [...table.createSql.matchAll(/(?:\(|,)\s*(?:PRIMARY KEY|UNIQUE KEY|KEY)\b\s*(?:`[^`]+`\s*)?\(((?:[^()]|\(\d+\))*)\)/g)];
  assert.equal(definitions.length, declarations.length, `索引语法异常：${table.name}`);
  for (const [, fields] of definitions) {
    let bytes = 0;
    for (const field of fields.split(",")) {
      const key = /^\s*(?:`([^`]+)`|(\w+))(?:\((\d+)\))?(?:\s+(?:ASC|DESC))?\s*$/i.exec(field);
      assert(key, `无效索引字段：${table.name} ${field}`);
      const name = key[1] ?? key[2];
      const prefix = key[3];
      const column = columns.get(name);
      assert(column, `未知索引字段：${table.name}.${name}`);
      const valueType = column.type.toUpperCase();
      const length = /^VARCHAR\((\d+)\)$/.exec(valueType);
      if (length) bytes += 4 * Math.min(Number(length[1]), prefix ? Number(prefix) : Infinity);
      else if (/^LONGTEXT|^TEXT/.test(valueType)) {
        assert(prefix, `TEXT 索引需要前缀：${table.name}.${name}`);
        bytes += Number(prefix) * 4;
      } else if (/^BIGINT|^DOUBLE/.test(valueType)) bytes += 8;
      else if (/^INT/.test(valueType)) bytes += 4;
      else if (/^TINYINT/.test(valueType)) bytes += 1;
      else throw new Error(`未识别的索引字段类型：${table.name}.${name}: ${column.type}`);
    }
    assert(bytes <= 3072, `复合索引长度超过 MySQL 5.7 InnoDB 16KB 页限制：${table.name} (${bytes} bytes)`);
    checkedIndexes++;
  }
}
console.log(`MySQL 5.7 静态 Schema 检查通过：业务表 ${MYSQL_TABLES.length}、历史归档表 ${MYSQL_ARCHIVE_TABLES.length}、索引 ${checkedIndexes}`);
console.log("注意：此检查不代替在真实 MySQL 5.7 实例上执行 DDL 和完整数据迁移。");
