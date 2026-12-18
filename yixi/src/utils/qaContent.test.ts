import { describe, expect, it } from "vitest";
import {
  isQaNotFoundError,
  isRouteLeavingDesktopAction,
  normalizeQaComment,
  normalizeQaContentDoc,
  normalizeQaPostCommentResult,
} from "./qaContent";
import { resolveDesktopPmDocAction, resolvePmDocToneColor } from "./pmDoc";

describe("qaContent PMDoc v1 & comment normalization", () => {
  it("normalizes PMDoc v1 content and resolves desktop actions cleanly", () => {
    const sampleImgUrl = ["https:", "", "img.local", "redeem.png"].join("/");
    const doc = normalizeQaContentDoc({
      schemaVersion: 1,
      blocks: [
        {
          type: "paragraph",
          inlines: [
            { type: "text", text: "点击前往 " },
            {
              type: "link",
              text: "兑换码中心",
              tone: "brand",
              bold: true,
              target: { kind: "action", binding: { default: "pm://action/open_page?page=redemption" } },
            },
          ],
        },
        {
          type: "image",
          fileId: "img-1",
          url: sampleImgUrl,
          alt: "兑换流程",
        },
      ],
    });

    expect(doc.schemaVersion).toBe(1);
    expect(doc.blocks).toHaveLength(2);
    const para = doc.blocks[0];
    expect(para?.type).toBe("paragraph");
    if (para?.type === "paragraph") {
      const link = para.inlines[1];
      expect(link?.type).toBe("link");
      if (link?.type === "link" && link.target.kind === "action") {
        const resolved = resolveDesktopPmDocAction(link.target.binding);
        expect(resolved?.underline).toBe(true);
        expect(isRouteLeavingDesktopAction(link.target.binding)).toBe(false);
      }
    }
  });

  it("degrades unsupported desktop actions to null without throwing", () => {
    expect(resolveDesktopPmDocAction({ default: "pm://action/open_page?page=nfc_center" })).toBeNull();
    const overridden = resolveDesktopPmDocAction({
      default: "pm://action/open_page?page=nfc_center",
      overrides: { desktop: "pm://action/open_page?page=settings" },
    });
    expect(overridden?.underline).toBe(true);

    const copy = resolveDesktopPmDocAction({ default: "pm://action/copy_text?text=PM-HELP-2026" });
    expect(copy?.isCopy).toBe(true);
    expect(copy?.underline).toBe(false);
  });

  it("falls back to answer plain text when doc is missing and maps semantic tones", () => {
    const fallback = normalizeQaContentDoc(null, "  纯文本兜底内容  ");
    expect(fallback).toEqual({
      schemaVersion: 1,
      blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "纯文本兜底内容" }] }],
    });
    expect(resolvePmDocToneColor("muted")).toBe("var(--text-secondary)");
    expect(resolvePmDocToneColor("brand")).toBe("var(--color-primary, #1677ff)");
  });

  it("normalizes comment nicknames and distinguishes top-level comments vs replies", () => {
    const cmt = normalizeQaComment({
      id: "c1",
      faqId: "qa-1",
      authorNickname: "用户A",
      content: "内容",
      hidden: false,
      createdAt: 100,
      replyCount: 1,
      replies: [
        {
          id: "r1",
          rootCommentId: "c1",
          replyToCommentId: "c1",
          replyToNickname: "用户A",
          authorNickname: "官方",
          isOfficial: true,
          content: "答复",
          hidden: false,
          createdAt: 200,
        },
      ],
    });
    expect(cmt.authorName).toBe("用户A");
    expect(cmt.replies[0]?.authorName).toBe("官方");
    expect(cmt.replies[0]?.replyToName).toBe("用户A");

    const topResult = normalizeQaPostCommentResult({
      id: "c2",
      faqId: "qa-1",
      rootCommentId: null,
      authorNickname: "测试者",
      content: "主楼",
      createdAt: 300,
    });
    expect(topResult.kind).toBe("comment");

    const replyResult = normalizeQaPostCommentResult({
      id: "r2",
      faqId: "qa-1",
      rootCommentId: "c2",
      replyToCommentId: "c2",
      replyToNickname: "测试者",
      authorNickname: "回复者",
      content: "楼中楼",
      createdAt: 400,
    });
    expect(replyResult.kind).toBe("reply");
    expect(isQaNotFoundError(new Error("Error invoking remote method 'qa:detail': Error: 问题不存在或已撤下"))).toBe(true);
  });
});
