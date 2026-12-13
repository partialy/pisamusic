import { describe, it, expect } from "vitest";
import { friendlyLogFields, friendlyLogSummary, friendlyLogTitle, stripTechnicalLocation } from "../../src/utils/clientLogDisplay";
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
  it("hides domains, URLs, and API paths from title, summary, and detail fields", () => {
    const row = makeRow();
    const title = friendlyLogTitle(row);
    const summary = friendlyLogSummary(row);
    const fields = friendlyLogFields(row);
    const combined = [title, summary, ...fields.map(f => f.label + ":" + f.value)].join("\n");

    expect(title).toBe("音源网络请求");
    expect(summary).toContain("失败");
    expect(summary).toContain("HTTP 502");
    expect(summary).toContain("320 ms");
    expect(combined).not.toContain(sampleHost);
    expect(combined).not.toContain("/music-service");
    expect(combined).not.toContain("https:");
    expect(combined).not.toContain("requestPath");
    expect(combined).not.toContain("x-secret");
  });

  it("strips technical URLs and paths from free text", () => {
    expect(stripTechnicalLocation("POST " + sampleUrl + " failed")).toBe("POST failed");
    expect(stripTechnicalLocation("请求 /api/v2/song/url 超时")).toBe("请求 超时");
  });
});
