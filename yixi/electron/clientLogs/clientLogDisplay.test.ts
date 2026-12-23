import { describe, it, expect } from "vitest";
import { friendlyLogFields, friendlyLogSummary, friendlyLogTitle, toPublicClientLogRow } from "../../src/utils/clientLogDisplay";
import type { ClientLogRow } from "../../src/types/clientLogs";

const sampleHost = "api.demo.example";
const samplePath = "/music-service/qq/song/url";
const sampleUrl = ["https", "://", sampleHost, samplePath].join("");

function makeRow(overrides: Partial<ClientLogRow> = {}): ClientLogRow {
  return {
    eventId: "evt-1",
    traceId: "trace-123456",
    spanId: "span-1",
    parentSpanId: null,
    sessionId: "sess-1",
    occurredAt: 1700000000000,
    elapsedMs: 100,
    category: "network",
    level: "ERROR",
    eventName: "network_gateway",
    outcome: "failed",
    source: "qq",
    durationMs: 320,
    errorCode: "HTTP_502",
    message: "GET " + sampleUrl + " -> http_502 (320ms)",
    payloadJson: JSON.stringify({
      method: "GET",
      requestHost: sampleHost,
      requestPath: samplePath,
      status: 502,
      errorMessage: "connect ETIMEDOUT " + sampleUrl,
      responseHeaders: { "x-secret": "hidden" },
    }),
    schemaVersion: 1,
    uploaded: false,
    ...overrides,
  };
}

describe("clientLogDisplay", () => {
  it("shows only error code and duration for current network records", () => {
    const row = makeRow({
      eventName: "http_request",
      payloadJson: JSON.stringify({ method: "GET", host: sampleHost, path: samplePath, status: 502 }),
    });
    const title = friendlyLogTitle(row);
    const summary = friendlyLogSummary(row);
    const fields = friendlyLogFields(row);
    const combined = [title, summary, ...fields.map(f => f.label + ":" + f.value)].join("\n");

    expect(title).toBe("网络请求");
    expect(summary).toBe("HTTP 502 · 320 ms");
    expect(fields.map(field => field.label)).toEqual(["事件", "分类", "等级", "时间", "错误码", "耗时", "上报状态"]);
    expect(combined).not.toContain(sampleHost);
    expect(combined).not.toContain("/music-service");
    expect(combined).not.toContain("https:");
    expect(combined).not.toContain("requestPath");
    expect(combined).not.toContain("x-secret");
  });

  it("keeps a legacy status code while dropping free text and request details", () => {
    const row = makeRow({ errorCode: null });
    const summary = toPublicClientLogRow(row);
    expect(summary).toMatchObject({ traceId: row.traceId, errorCode: "HTTP_502", durationMs: 320, payloadJson: "{}", message: "" });
    expect(friendlyLogSummary(summary)).toBe("HTTP 502 · 320 ms");
    expect(JSON.stringify(summary)).not.toContain(sampleHost);
    expect(JSON.stringify(summary)).not.toContain(samplePath);
  });

  it("does not surface a successful status or fall back to diagnostic messages", () => {
    const row = makeRow({
      eventName: samplePath,
      category: "playback",
      level: "INFO",
      errorCode: sampleUrl,
      outcome: "ok",
      durationMs: 0,
      payloadJson: '{"status":200}',
    });
    expect(friendlyLogTitle(row)).toBe("播放事件");
    expect(friendlyLogSummary(row)).toBe("0 ms");
    expect(toPublicClientLogRow(row)).toMatchObject({ eventName: "diagnostic_event", errorCode: null });
  });
});
