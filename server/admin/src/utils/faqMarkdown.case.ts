import test from "node:test";
import assert from "node:assert/strict";
import { extractPmDocPlainText } from "../shared/pmDoc/protocol";
import { FAQ_MARKDOWN_MAX_BYTES, parseFaqMarkdown, readFaqMarkdownFile } from "./faqMarkdown";

const fence = "```";
const block = (n: number, title = "问题" + n, html = "<p>正文</p>") => ["## " + n + ". " + title, "", fence + "html", html, fence].join("\n");
const document = (blocks: string[]) => ["---", ...blocks.flatMap((value) => ["", value, "", "---"])].join("\n");

test("按固定模板提取序号、标题并转为 PMDoc v1，兼容 BOM 与 CRLF", () => {
  const html1 = "<p>同一音源通常包含多个音质档位。</p>\n<p>当前开放的音质已可满足绝大多数场景。</p>";
  const html2 = "<p>设置下载次数限额，主要是为了防止高频下载。</p>";
  const r = parseFaqMarkdown("\uFEFF" + document([block(1, "为什么限制播放音质？", html1), block(2, "为什么限制下载次数？", html2)]).replace(/\n/g, "\r\n"));
  assert.equal(r.candidateCount, 2);
  assert.equal(r.issues.length, 0);
  assert.deepEqual(
    r.items.map((x) => ({
      title: x.title,
      sortOrder: x.sortOrder,
      visible: x.visible,
      schemaVersion: x.content.schemaVersion,
      plain: extractPmDocPlainText(x.content),
    })),
    [
      {
        title: "为什么限制播放音质？",
        sortOrder: 1,
        visible: true,
        schemaVersion: 1,
        plain: "同一音源通常包含多个音质档位。 当前开放的音质已可满足绝大多数场景。",
      },
      {
        title: "为什么限制下载次数？",
        sortOrder: 2,
        visible: true,
        schemaVersion: 1,
        plain: "设置下载次数限额，主要是为了防止高频下载。",
      },
    ],
  );
  assert.notEqual(r.items[0]!.id, r.items[1]!.id);
});

test("异常块跳过并保留行号，未闭合围栏不吞掉后续问题", () => {
  const r = parseFaqMarkdown(document([block(1), ["## 2. 错误", fence + "html", "<p>未闭合</p>"].join("\n"), block(3), "## 无序号\n" + fence + "html\n<p>异常</p>\n" + fence, block(5)]));
  assert.deepEqual(r.items.map((x) => x.sortOrder), [1, 3, 5]);
  assert.deepEqual(r.issues.map((x) => x.blockIndex), [2, 4]);
  assert.match(r.issues[0]!.message, /结束围栏/);
  assert.match(r.issues[1]!.message, /标题/);
  assert.ok(r.issues.every((x) => x.errorLine >= x.startLine && x.errorLine <= x.endLine));
});

test("首尾边界必需，空白重复分隔符忽略，重复标题和序号只警告", () => {
  assert.equal(parseFaqMarkdown(block(1) + "\n---").items.length, 0);
  assert.equal(parseFaqMarkdown("---\n" + block(1)).items.length, 0);
  assert.equal(parseFaqMarkdown("---\n\n---\n").candidateCount, 0);
  const r = parseFaqMarkdown(document([block(1, "相同标题"), block(1, "相同标题")]));
  assert.equal(r.items.length, 2);
  assert.equal(r.warnings.length, 2);
});

test("99 条候选可解析，100 条含异常块也整文件拒绝", () => {
  const blocks = Array.from({ length: 99 }, (_, i) => block(i + 1));
  assert.equal(parseFaqMarkdown(document(blocks)).items.length, 99);
  assert.throws(() => parseFaqMarkdown(document([...blocks, "异常内容"])), /最多包含99/);
});

test("文件类型、大小、非法 UTF-8 与空文件校验", async () => {
  const valid = new File([document([block(1)])], "FAQ.MD");
  assert.equal((await readFaqMarkdownFile(valid)).items.length, 1);
  await assert.rejects(readFaqMarkdownFile(new File(["文本"], "a.txt")), /\.md/);
  await assert.rejects(readFaqMarkdownFile(new File([new Uint8Array([0xff, 0xfe])], "a.md")), /UTF-8/);
  await assert.rejects(readFaqMarkdownFile(new File(["---"], "a.md")), /没有可识别/);
  await assert.rejects(
    readFaqMarkdownFile({
      name: "a.md",
      size: FAQ_MARKDOWN_MAX_BYTES + 1,
      arrayBuffer: async () => {
        throw new Error("不应读取");
      },
    }),
    /5 MiB/,
  );
});
