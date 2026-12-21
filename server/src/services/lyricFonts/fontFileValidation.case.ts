import assert from "node:assert/strict";
import test from "node:test";
import {
  LyricFontValidationError,
  MAX_LYRIC_FONT_BYTES,
  detectFontFormat,
  safeFontId,
  validateFontBuffer,
} from "./fontFileValidation";

test("detectFontFormat recognizes TTF (00010000 and true) and OTF (OTTO)", () => {
  assert.equal(detectFontFormat(Buffer.from([0x00, 0x01, 0x00, 0x00, 0x00])), "ttf");
  assert.equal(detectFontFormat(Buffer.from("true1234")), "ttf");
  assert.equal(detectFontFormat(Buffer.from("OTTO1234")), "otf");
});

test("detectFontFormat rejects TTC collections and invalid magic bytes", () => {
  assert.throws(() => detectFontFormat(Buffer.from("ttcf0000")), LyricFontValidationError);
  assert.throws(() => detectFontFormat(Buffer.from("PNG\r\n")), LyricFontValidationError);
  assert.throws(() => detectFontFormat(Buffer.from([0x00, 0x01])), LyricFontValidationError);
});

test("validateFontBuffer checks extension match, sha256, mimeType, and size bounds", () => {
  const ttf = Buffer.from([0x00, 0x01, 0x00, 0x00, 0x10, 0x20, 0x30]);
  const res = validateFontBuffer(ttf, "HarmonyOS_Sans_SC.ttf");
  assert.equal(res.format, "ttf");
  assert.equal(res.mimeType, "font/ttf");
  assert.equal(res.sizeBytes, ttf.length);
  assert.match(res.sha256, /^[0-9a-f]{64}$/);

  const otf = Buffer.from("OTTO\x00\x01\x02");
  const otfRes = validateFontBuffer(otf, "LXGWWenKai.OTF");
  assert.equal(otfRes.format, "otf");
  assert.equal(otfRes.mimeType, "font/otf");

  assert.throws(() => validateFontBuffer(ttf, "wrong.otf"), LyricFontValidationError);
  assert.throws(() => validateFontBuffer(otf, "wrong.ttf"), LyricFontValidationError);
  assert.throws(() => validateFontBuffer(ttf, "bad.woff2"), LyricFontValidationError);
  assert.throws(() => validateFontBuffer(Buffer.alloc(0), "empty.ttf"), LyricFontValidationError);
  assert.throws(
    () => validateFontBuffer(Buffer.alloc(MAX_LYRIC_FONT_BYTES + 1), "huge.ttf"),
    LyricFontValidationError
  );
});

test("safeFontId accepts lowercase slugs and rejects unsafe values", () => {
  assert.equal(safeFontId("lxgw-wenkai_v1"), true);
  assert.equal(safeFontId("a"), false);
  assert.equal(safeFontId("../evil"), false);
  assert.equal(safeFontId("UpperCase"), false);
  assert.equal(safeFontId("-leading-dash"), false);
});
