
const assert = require("node:assert/strict");
const test = require("node:test");
const { loadTypescript } = require("./loadTypescript.cjs");

const protocol = loadTypescript("shared/pmAction/protocol.ts");
const { buildQaFaqPayload, canSaveQaFaq, createQaFaqDraft, unusedFaqFiles } =
  loadTypescript("utils/faqV2.ts");

test("FAQ V2 编辑稿保留排序、并发版本和图片归属，提交时移除临时展示地址", () => {
  const item = {
    id: "faq-id", title: " 图文内容 ", updatedAt: 42, permission: "readonly", status: "hidden",
    askerName: "提问人", sortOrder: 9, answer: "截图 正文",
    content: {
      schemaVersion: 1,
      blocks: [
        { type: "image", fileId: "file-id", alt: "截图", url: "https://example.test/image.png" },
        { type: "paragraph", inlines: [{ type: "text", text: " 正文 " }] },
      ],
    },
  };
  const draft = createQaFaqDraft(item);
  assert.equal(draft.answerSummary, "");
  assert.equal(draft.status, "hidden");
  assert.equal(canSaveQaFaq(draft), true);
  const payload = buildQaFaqPayload(draft);
  assert.equal(payload.title, "图文内容");
  assert.equal(payload.expectedUpdatedAt, 42);
  assert.equal(payload.permission, "readonly");
  assert.equal(payload.sortOrder, 9);
  assert.deepEqual(payload.content, {
    schemaVersion: 1,
    blocks: [
      { type: "image", fileId: "file-id", alt: "截图" },
      { type: "paragraph", inlines: [{ type: "text", text: " 正文 " }] },
    ],
  });
  assert.deepEqual(unusedFaqFiles(payload, new Set(["file-id", "discarded-id"])), ["discarded-id"]);
  assert.equal(createQaFaqDraft({ ...item, answer: "管理员编写的摘要" }).answerSummary, "管理员编写的摘要");
});

test("答案提交保留各平台动作，草稿拒绝空文档和无效动作", () => {
  const redemption = protocol.buildAction("open_page", { page: "redemption" });
  const copy = protocol.buildAction("copy_text", { text: "ABC" });
  const draft = createQaFaqDraft(undefined, "draft-id");
  const makeDraft = (binding) => ({
    ...draft,
    title: "问题",
    content: {
      schemaVersion: 1,
      blocks: [{
        type: "paragraph",
        inlines: [{ type: "link", text: "去兑换", target: { kind: "action", binding } }],
      }],
    },
  });
  const valid = makeDraft({ default: redemption, overrides: { desktop: copy } });
  assert.equal(canSaveQaFaq({ ...draft, title: "问题" }), false);
  assert.equal(canSaveQaFaq(makeDraft({ default: "invalid" })), false);
  assert.equal(canSaveQaFaq(valid), true);
  const binding = buildQaFaqPayload(valid).content.blocks[0].inlines[0].target.binding;
  assert.equal(protocol.selectAction(binding, "android"), redemption);
  assert.equal(protocol.selectAction(binding, "desktop"), copy);
});
