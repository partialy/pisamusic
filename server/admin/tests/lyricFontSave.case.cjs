const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const ts = require("typescript");

const client = {
  fetchWithAuth: () => { throw new Error("测试必须替换 HTTP 请求"); },
  parseJson: response => response.json(),
  uploadStorageFile: () => { throw new Error("保存流程不得上传文件"); },
};
const { outputText } = ts.transpileModule(fs.readFileSync(path.join(__dirname, "../src/api/lyricFonts.ts"), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
});
const api = { exports: {} };
new Function("exports", "require", outputText)(api.exports, name => {
  assert.equal(name, "./client");
  return client;
});
const { saveLyricFont } = api.exports;
const id = "c7b12408-9ffc-4fc5-b01d-86810faf9e5d";
const submission = { submissionId: id, payload: { name: "字体", regularSessionId: "uploaded-session" } };
const base = "/api/admin/lyric-fonts";

test("504 后按同一个提交 ID 确认，保存成功时复用回执", async t => {
  const calls = [];
  let confirming = 0;
  t.mock.method(client, "fetchWithAuth", async (url, init) => {
    calls.push([url, init.method]);
    if (init.method === "POST") {
      assert.deepEqual(JSON.parse(init.body), { ...submission.payload, submissionId: id });
      return new Response("<html>Gateway Timeout</html>", { status: 504 });
    }
    return Response.json({ success: true, data: { status: "saved", fontId: "sample-font" } });
  });
  const upload = t.mock.method(client, "uploadStorageFile", () => { throw new Error("保存重试不得上传文件"); });

  assert.equal(await saveLyricFont(submission, false, () => { confirming++; }), true);
  assert.equal(confirming, 1);
  assert.deepEqual(calls, [[base, "POST"], [`${base}/submissions/${id}`, "GET"]]);
  assert.equal(upload.mock.callCount(), 0);
});

test("回执未确认时重发同一保存请求，继续使用原上传会话", async t => {
  const calls = [];
  t.mock.method(client, "fetchWithAuth", async (url, init) => {
    calls.push([url, init.method]);
    if (init.method === "GET") return Response.json({ success: true, data: { status: "unconfirmed" } });
    assert.deepEqual(JSON.parse(init.body), { ...submission.payload, submissionId: id });
    return Response.json({ success: true, data: { id: "sample-font" } });
  });

  assert.equal(await saveLyricFont(submission, true, () => {}), true);
  assert.deepEqual(calls, [[`${base}/submissions/${id}`, "GET"], [base, "POST"]]);
});
