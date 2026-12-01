import { faqTables, faqIndexes } from "./mysql/faqItems";
export const FAQ_SQL = faqTables.map(t => "CREATE TABLE IF NOT EXISTS " + t.name + " (\n" +
  [...t.columns.map(c => c.name + " " + c.sqliteType + " NOT NULL"), "PRIMARY KEY (id)"].join(",\n") + "\n);").join("\n") +
  "\n" + faqIndexes.map(i => "CREATE INDEX IF NOT EXISTS " + i.name + " ON faq_items(" + i.columns.join(",") + ");").join("\n");
