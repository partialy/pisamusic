import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import assert from "node:assert/strict";
import { test } from "node:test";
import {
  extractPmDocFileIds,
  extractPmDocPlainText,
  hydratePmDocImages,
  parsePmDoc,
  PmDocValidationError,
  renderPmDocTemplate,
  serializeStoredPmDoc,
  type PmDoc,
  type PmDocPreset,
} from "./pmDocService";

type SharedCase = {
  name: string;
  preset?: PmDocPreset;
  allowUnknownBlocks?: boolean;
  input: unknown;
  error?: string;
  expectedBlockCount?: number;
  expectedPlainText?: string;
  expectedFileIds?: string[];
};

const casesPath = resolve(__dirname, "../../../shared/pm-doc/test-cases.json");
const sharedCases = JSON.parse(readFileSync(casesPath, "utf8")) as SharedCase[];

for (const tc of sharedCases) {
  test(`shared pm-doc case: ${tc.name}`, () => {
    if (tc.error) {
      assert.throws(
        () => parsePmDoc(tc.input, { preset: tc.preset, allowUnknownBlocks: tc.allowUnknownBlocks }),
        (err: unknown) => err instanceof PmDocValidationError && err.code === tc.error,
      );
      return;
    }
    const doc = parsePmDoc(tc.input, { preset: tc.preset, allowUnknownBlocks: tc.allowUnknownBlocks });
    if (tc.expectedBlockCount !== undefined) {
      assert.equal(doc.blocks.length, tc.expectedBlockCount);
    }
    if (tc.expectedPlainText !== undefined) {
      assert.equal(extractPmDocPlainText(doc), tc.expectedPlainText);
    }
    if (tc.expectedFileIds !== undefined) {
      assert.deepEqual(extractPmDocFileIds(doc), tc.expectedFileIds);
    }
  });
}

test("renderPmDocTemplate interpolates JSON leaf strings safely without HTML injection", () => {
  const tpl: PmDoc = parsePmDoc(
    {
      schemaVersion: 1,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "恭喜 {{nick}} 获得 " },
            { type: "text", text: "+{{quota}} 次", bold: true, tone: "emerald" },
          ],
        },
        {
          type: "action_bar",
          actions: [
            {
              label: "查看工单 {{ticketNo}}",
              binding: { default: "pm://action/open_page?page=feedback_history" },
            },
          ],
        },
      ],
    },
    { preset: "notification" },
  );

  const rendered = renderPmDocTemplate(tpl, {
    nick: "<script>alert(1)</script>",
    quota: 100,
    ticketNo: "#84",
  });

  const plain = extractPmDocPlainText(rendered);
  assert.equal(plain, "恭喜 <script>alert(1)</script> 获得 +100 次");
  const actionBar = rendered.blocks[1];
  assert.equal(actionBar.type, "action_bar");
  assert.equal(actionBar.actions[0].label, "查看工单 #84");
});

test("hydratePmDocImages strips stored urls and hydrates only valid https urls", async () => {
  const oldUrl = ["https:", "", "cdn.partialy.test", "old.png"].join("/");
  const freshUrl = ["https:", "", "cdn.partialy.test", "fresh.png"].join("/");
  const doc = parsePmDoc(
    {
      schemaVersion: 1,
      blocks: [
        { type: "image", fileId: "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d", alt: "图1", url: oldUrl },
      ],
    },
    { preset: "announcement" },
  );

  const stored = JSON.parse(serializeStoredPmDoc(doc)) as PmDoc;
  assert.equal(stored.blocks[0].type, "image");
  assert.equal("url" in stored.blocks[0], false);

  const hydrated = await hydratePmDocImages(stored, async () => freshUrl);
  assert.equal(hydrated.blocks[0].type, "image");
  assert.equal(hydrated.blocks[0].url, freshUrl);
});
