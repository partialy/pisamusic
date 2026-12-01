import { describe, expect, it } from "vitest";
import { normalizeAnnouncementContent, parseAnnouncementAction } from "./homeAnnouncement";

describe("desktop announcement content", () => {
  it("keeps text styling in a version 2 content container", () => {
    const text = { type: "text", text: "公告", color: "#a1b2c3", bold: true, italic: true };
    const content = { schemaVersion: 2, blocks: [text] };

    expect(normalizeAnnouncementContent(content)).toEqual(content);
  });

  it("keeps legacy text and drops an unsafe color without dropping text", () => {
    expect(normalizeAnnouncementContent({
      schemaVersion: 2,
      blocks: [{ type: "text", text: "旧公告", color: "constructor" }],
    }).blocks).toEqual([{ type: "text", text: "旧公告" }]);
  });

  it("preserves four-digit colors and falls back for historical malformed highlights", () => {
    const action = null;
    const blocks = [
      { type: "text", text: "文字", color: "#abcd" },
      { type: "highlight", text: "四位", color: "#abcd", action },
      { type: "highlight", text: "五位", color: "#abcde", action },
      { type: "highlight", text: "七位", color: "#abcdef0", action },
    ];

    expect(normalizeAnnouncementContent({ schemaVersion: 2, blocks }).blocks).toEqual([
      blocks[0], blocks[1], { ...blocks[2], color: "neutral" }, { ...blocks[3], color: "neutral" },
    ]);
  });

  it("only accepts the new binding and supported platform", () => {
    const binding={default:"pm://action/open_page?page=discover"};
    expect(parseAnnouncementAction(binding)).toEqual(binding);
    expect(parseAnnouncementAction({type:"page",page:"discover"})).toBeNull();
    expect(parseAnnouncementAction({default:"pm://action/open_page?page=unknown"})).toBeNull();
    expect(parseAnnouncementAction({default:"pm://action/scan"})).toBeNull();
    const override={default:"pm://action/scan",overrides:{desktop:"pm://action/open_page?page=settings"}};
    expect(parseAnnouncementAction(override)).toEqual(override);
  });
  it("preserves encoded URL mode and rejects unsafe URLs", () => {
    const link={default:"pm://action/open_url?mode=no_header&url=https%3A%2F%2Fexample.com"};
    expect(parseAnnouncementAction(link)).toEqual(link);
    expect(parseAnnouncementAction({default:"pm://action/open_url?mode=header&url=file%3A%2F%2Fa"})).toBeNull();
  });
});
