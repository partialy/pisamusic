import assert from "node:assert/strict";
import { test } from "node:test";
import { mergeCookie, neteaseRequestCookie, parseCookie, validateCookie } from "./cookie";
import { encryptCredential, decryptCredential } from "./secret";
import { CredentialPool, type CredentialCandidate } from "./pool";

test("Cookie 完整保存、首个等号和空值", () => {
  const raw = "MUSIC_U=a=b; unknown=; os=pc";
  assert.equal(validateCookie(raw), raw);
  assert.deepEqual(parseCookie(raw)[0], { name: "MUSIC_U", value: "a=b" });
  assert.equal(neteaseRequestCookie(raw), "MUSIC_U=a=b; unknown=; os=android; appver=9.6.22");
  assert.equal(mergeCookie(raw, [{ name: "MUSIC_U", value: "x=y" }]), "MUSIC_U=x=y; unknown=; os=pc");
  assert.throws(() => validateCookie("a=1\r\nInjected: true"));
  assert.throws(() => validateCookie("a=1;;b=2"));
});

test("凭据加密认证且绑定账号上下文", () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  try {
    delete process.env.MUSIC_CREDENTIALS_KEY;
    assert.throws(() => encryptCredential("a=1", "kg:1"));
    process.env.MUSIC_CREDENTIALS_KEY = "a".repeat(64);
    const encrypted = encryptCredential("a=1", "kg:1");
    assert.notEqual(encrypted, encryptCredential("a=1", "kg:1"));
    assert.equal(decryptCredential(encrypted, "kg:1"), "a=1");
    assert.throws(() => decryptCredential(encrypted, "kg:2"));
  } finally {
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("账号池轮询、优先级和冷却过滤", () => {
  const row = (id: string, priority: number, extra: Partial<CredentialCandidate> = {}): CredentialCandidate =>
    ({ id, source: "kg", enabled: true, status: "healthy", priority, cooldownUntil: null, ...extra });
  const rows = [row("b", 2), row("a", 1), row("c", 0, { status: "invalid" }),
    row("d", 0, { status: "cooldown", cooldownUntil: 100 }), row("e", 0, { enabled: false })];
  const pool = new CredentialPool();
  assert.deepEqual(pool.candidates("kg", rows, "round-robin", 50).map(r => r.id), ["a", "b"]);
  pool.markAttempt("kg", "a");
  assert.deepEqual(pool.candidates("kg", rows, "round-robin", 50).map(r => r.id), ["b", "a"]);
  assert.deepEqual(pool.candidates("kg", rows, "priority", 101).map(r => r.id), ["d", "a", "b"]);
});
