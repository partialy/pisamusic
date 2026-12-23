import { describe, expect, it } from "vitest";
import { getAnnouncementPreview, normalizeAnnouncementContent, parseAnnouncementAction } from "./homeAnnouncement";

describe("desktop announcement content (PMDoc v1)", () => {
  it("normalizes valid PMDoc v1 and strips unknown future blocks gracefully", () => {
    const doc = {
      schemaVersion: 1 as const,
      blocks: [
        {
          type: "paragraph" as const,
          inlines: [
            { type: "text" as const, text: "公告正文", bold: true, tone: "brand" as const },
          ],
        },
        { type: "future_song_card", songId: "wy-1" },
      ],
    };
    const normalized = normalizeAnnouncementContent(doc);
    expect(normalized.schemaVersion).toBe(1);
    expect(normalized.blocks).toHaveLength(1);
    expect(getAnnouncementPreview(normalized)).toBe("公告正文");
  });

  it("hides image file names while keeping real captions in preview", () => {
    const doc = normalizeAnnouncementContent({
      schemaVersion: 1 as const,
      blocks: [
        { type: "image" as const, fileId: "img-1", alt: "pindao.webp" },
        { type: "image" as const, fileId: "img-2", alt: "兑换流程" },
      ],
    });
    expect(doc.blocks[0]).toMatchObject({ type: "image", alt: "" });
    expect(doc.blocks[1]).toMatchObject({ type: "image", alt: "兑换流程" });
    expect(getAnnouncementPreview(doc)).toBe("兑换流程");
    expect(getAnnouncementPreview(normalizeAnnouncementContent({
      schemaVersion: 1 as const,
      blocks: [{ type: "image" as const, fileId: "img-3", alt: "exec-322a692e_270x270.png" }],
    }))).toBe("【图片】");
  });

  it("falls back to default placeholder text when payload is malformed", () => {
    const normalized = normalizeAnnouncementContent({ schemaVersion: 99, blocks: [] });
    expect(getAnnouncementPreview(normalized)).toBe("暂无公告");
  });

  it("only accepts the new binding and supported platform", () => {
    const binding = { default: "pm://action/open_page?page=discover" };
    expect(parseAnnouncementAction(binding)).toEqual(binding);
    expect(parseAnnouncementAction({ type: "page", page: "discover" })).toBeNull();
    expect(parseAnnouncementAction({ default: "pm://action/open_page?page=unknown" })).toBeNull();
    expect(parseAnnouncementAction({ default: "pm://action/scan" })).toBeNull();
    const override = { default: "pm://action/scan", overrides: { desktop: "pm://action/open_page?page=settings" } };
    expect(parseAnnouncementAction(override)).toEqual(override);
  });

  it("preserves encoded URL mode and rejects unsafe URLs", () => {
    const link = { default: "pm://action/open_url?mode=no_header&url=https%3A%2F%2Fexample.com" };
    expect(parseAnnouncementAction(link)).toEqual(link);
    expect(parseAnnouncementAction({ default: "pm://action/open_url?mode=header&url=file%3A%2F%2Fa" })).toBeNull();
  });
});
