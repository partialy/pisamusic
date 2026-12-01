import { scheduledTaskTables, scheduledTaskIndexes } from "./mysql/scheduledTasks";

export const SCHEDULED_TASK_SQL = scheduledTaskTables.map(table => {
  const fields = table.columns.map(column => column.name + " " + column.sqliteType +
    (column.name === "id" ? " PRIMARY KEY NOT NULL" : column.nullable ? "" : " NOT NULL"));
  const indexes = scheduledTaskIndexes[table.name]!.map(index => "CREATE " + (index.unique ? "UNIQUE " : "") +
    "INDEX IF NOT EXISTS " + index.name + " ON " + table.name + "(" + index.fields.join(",") + ");");
  return "CREATE TABLE IF NOT EXISTS " + table.name + " (\n" + fields.join(",\n") + "\n);\n" + indexes.join("\n");
}).join("\n") + "\n";
