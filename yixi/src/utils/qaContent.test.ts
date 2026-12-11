import { describe, expect, it } from "vitest";
import {
  clampEndWrap,
  isCopyQaAction,
  isQaNotFoundError,
  isRouteLeavingDesktopAction,
  normalizeQaComment,
  normalizeQaContentBlocks,
  normalizeQaPostCommentResult,
  resolveQaColor,
  shouldUnderlineQaAction,
} from "./qaContent";

describe("qaContent V2 blocks & normalization", () => {
  it("sorts content blocks by sort ascending, clamps end_wrap to 0..3, and preserves inline seamless flow", () => {
    const sampleImgUrl = ["https:", "", "img.local", "redeem.png"].join("/");
    const blocks = normalizeQaContentBlocks([
      { sort: 3, type: "text", content: " 结束。", end_wrap: 99 },
      {
        sort: 2,
        type: "text",
        content: "兑换码中心",
        color: "primary",
        bold: true,
        action: { default: "pm://action/open_page?page=redemption" },
        end_wrap: 0,
      },
      { sort: 1, type: "text", content: "点击前往 ", end_wrap: -2 },
      {
        sort: 4,
        type: "image",
        fileId: "img-1",
        content: sampleImgUrl,
        alt: "兑换流程",
      },
    ]);

    expect(blocks).toHaveLength(4);
    expect(blocks.map((b) => b.sort)).toEqual([1, 2, 3, 4]);
    expect(blocks[0].end_wrap).toBe(0);
    expect(blocks[1].type).toBe("text");
    if (blocks[1].type === "text") {
      expect(blocks[1].action?.default).toBe("pm://action/open_page?page=redemption");
      expect(shouldUnderlineQaAction(blocks[1].action)).toBe(true);
      expect(isRouteLeavingDesktopAction(blocks[1].action)).toBe(false);
    }
    expect(blocks[2].end_wrap).toBe(3);
    expect(blocks[3].type).toBe("image");
    expect(blocks[3].end_wrap).toBe(1);
    expect(blocks[3].content).toBe(sampleImgUrl);
  });

  it("degrades unsupported desktop actions to plain highlighted text without throwing", () => {
    const blocks = normalizeQaContentBlocks([
      {
        sort: 1,
        type: "text",
        content: "安卓数据管理",
        color: "warning",
        action: { default: "pm://action/open_page?page=data_management" },
        end_wrap: 0,
      },
      {
        sort: 2,
        type: "text",
        content: "桌面覆盖设置",
        color: "primary",
        action: {
          default: "pm://action/open_page?page=data_management",
          overrides: { desktop: "pm://action/open_page?page=settings" },
        },
        end_wrap: 0,
      },
      {
        sort: 3,
        type: "text",
        content: "PM-HELP-2026",
        color: "warning",
        action: { default: "pm://action/copy_text?text=PM-HELP-2026" },
        end_wrap: 0,
      },
    ]);

    expect(blocks).toHaveLength(3);
    const [androidOnly, overridden, copyBlock] = blocks;
    if (androidOnly.type === "text") {
      expect(androidOnly.action).toBeUndefined();
      expect(androidOnly.unsupportedAction).toBe(true);
    }
    if (overridden.type === "text") {
      expect(overridden.action).toBeTruthy();
      expect(overridden.unsupportedAction).toBeUndefined();
      expect(shouldUnderlineQaAction(overridden.action)).toBe(true);
      expect(isRouteLeavingDesktopAction(overridden.action)).toBe(true);
    }
    if (copyBlock.type === "text") {
      expect(isCopyQaAction(copyBlock.action)).toBe(true);
      expect(shouldUnderlineQaAction(copyBlock.action)).toBe(false);
      expect(isRouteLeavingDesktopAction(copyBlock.action)).toBe(false);
    }
  });

  it("falls back to answer plain text when content array is empty and supports muted/neutral/hex colors", () => {
    const fallback = normalizeQaContentBlocks([], "  纯文本兜底内容  ");
    expect(fallback).toEqual([{ sort: 0, type: "text", content: "纯文本兜底内容", end_wrap: 0 }]);

    expect(resolveQaColor("muted")).toBe("var(--text-secondary)");
    expect(resolveQaColor("neutral")).toBe("var(--text-secondary)");
    expect(resolveQaColor("primary")).toBe("var(--color-primary)");
    expect(resolveQaColor("#2897ff")).toBe("#2897ff");
    expect(resolveQaColor("invalid-color")).toBeUndefined();
    expect(clampEndWrap(undefined, 1)).toBe(1);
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
    expect(cmt.replies[0].authorName).toBe("官方");
    expect(cmt.replies[0].replyToName).toBe("用户A");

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
