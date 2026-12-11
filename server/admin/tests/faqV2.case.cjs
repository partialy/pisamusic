
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const ts = require("typescript");

// 同一套纯函数由 Vite 打包，定向单测以 CommonJS 转译后运行。
function loadTypescript(relative, imports = {}) {
  const file = path.resolve(__dirname, "..", relative);
  const source = fs.readFileSync(file, "utf8");
  const { outputText } = ts.transpileModule(source, {
    fileName: file,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  });
  const mod = { exports: {} };
  const load = name => {
    if (!Object.hasOwn(imports, name)) throw Error("测试模块未声明依赖 " + name);
    return imports[name];
  };
  new Function("module", "exports", "require", outputText)(mod, mod.exports, load);
  return mod.exports;
}

const protocol = loadTypescript("src/shared/pmAction/protocol.ts");
const { buildQaFaqPayload, canSaveQaFaq, createQaFaqDraft, faqPreviewAction, unusedFaqFiles } =
  loadTypescript("src/utils/faqV2.ts", { "../shared/pmAction/protocol": protocol });

test("FAQ V2 编辑稿保留排序、并发版本和图片归属，提交时移除临时展示地址", () => {
  const item = {
    id: "faq-id", title: " 图文内容 ", updatedAt: 42, permission: "readonly", status: "hidden",
    askerName: "提问人", sortOrder: 9, answer: "截图  正文 ",
    content: [
      { type: "image", fileId: "file-id", alt: "截图", content: "https://example.test/image.png", sort: 8, end_wrap: 1 },
      { type: "text", content: " 正文 ", end_wrap: 2, sort: 2 },
    ],
  };
  const draft = createQaFaqDraft(item);
  assert.equal(draft.answerSummary, "");
  assert.equal(draft.status, "hidden");
  assert.equal(canSaveQaFaq(draft), true);
  const payload = buildQaFaqPayload(draft);
  assert.equal(payload.title, "图文内容");
  assert.equal(payload.expectedUpdatedAt, 42);
  assert.equal(payload.permission, "readonly");
  assert.deepEqual(payload.content, [
    { type: "image", fileId: "file-id", alt: "截图", sort: 0, end_wrap: 1 },
    { type: "text", content: " 正文 ", end_wrap: 2, sort: 1 },
  ]);
  assert.deepEqual(unusedFaqFiles(payload, new Set(["file-id", "discarded-id"])), ["discarded-id"]);
  assert.equal(createQaFaqDraft({ ...item, answer: "管理员编写的摘要" }).answerSummary, "管理员编写的摘要");
});

test("答案预览按平台选择动作，草稿校验忽略空白文字", () => {
  const redemption = protocol.buildAction("open_page", { page: "redemption" });
  const copy = protocol.buildAction("copy_text", { text: "ABC" });
  const block = {
    type: "text", content: "去兑换", sort: 0, end_wrap: 0,
    action: { default: redemption, overrides: { desktop: copy } },
  };
  assert.equal(faqPreviewAction(block, "android"), protocol.describeAction(protocol.parseAction(redemption)));
  assert.equal(faqPreviewAction(block, "desktop"), protocol.describeAction(protocol.parseAction(copy)));
  assert.equal(faqPreviewAction({ ...block, action: { default: "invalid" } }, "desktop"), null);
  const draft = createQaFaqDraft(undefined, "draft-id");
  assert.equal(canSaveQaFaq({ ...draft, title: "问题", content: [{ ...block, content: " " }] }), false);
  assert.equal(canSaveQaFaq({ ...draft, title: "问题", content: [block] }), true);
});
