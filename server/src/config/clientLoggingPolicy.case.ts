import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  createDefaultClientLoggingPolicy,
  toPublicClientLoggingPolicy,
} from "./clientLoggingPolicy";
import { normalizeClientLogBatchInput } from "../db/clientLogStore";

describe("clientLoggingPolicy & clientLogStore", () => {
  it("renews expired policy expiresAt dynamically when publishing to clients", () => {
    const past = Date.now() - 30 * 24 * 60 * 60 * 1000;
    const stored = {
      ...createDefaultClientLoggingPolicy(past),
      autoUploadEnabled: true,
      issuedAt: past,
      expiresAt: past + 7 * 24 * 60 * 60 * 1000,
    };

    const now = Date.now();
    const pub = toPublicClientLoggingPolicy(stored, now);
    assert.equal(pub.autoUploadEnabled, true);
    assert.ok(pub.expiresAt >= now + 7 * 24 * 60 * 60 * 1000);
  });

  it("preserves ERROR level for transport failures and business-code network errors", () => {
    const { input } = normalizeClientLogBatchInput(
      {
        batchId: "batch-1",
        platform: "android",
        deviceId: "dev-1",
        appVersion: "3.7.0",
        triggerMode: "auto",
        policyRevision: 2,
        events: [
          {
            eventId: "evt-http-500",
            occurredAt: Date.now(),
            elapsedMs: 10,
            category: "network",
            level: "ERROR",
            eventName: "http_request",
            outcome: "http_500",
            message: "http 500",
            payloadJson: JSON.stringify({ status: 500, host: "a.test", path: "/x" }),
          },
          {
            eventId: "evt-biz-301",
            occurredAt: Date.now(),
            elapsedMs: 12,
            category: "network",
            level: "ERROR",
            eventName: "http_request",
            outcome: "biz_301",
            message: "FM Y 301",
            payloadJson: JSON.stringify({ status: 200, biz_code: 301 }),
          },
          {
            eventId: "evt-transport",
            occurredAt: Date.now(),
            elapsedMs: 15,
            category: "network",
            level: "ERROR",
            eventName: "http_request",
            outcome: "transport_failed",
            message: "timeout",
            payloadJson: JSON.stringify({ failure_stage: "connect" }),
          },
          {
            eventId: "evt-ok-200",
            occurredAt: Date.now(),
            elapsedMs: 20,
            category: "network",
            level: "INFO",
            eventName: "http_request",
            outcome: "http_200",
            message: "ok",
            payloadJson: JSON.stringify({ status: 200 }),
          },
        ],
      },
      "dev-1",
    );

    const byId = new Map(input.events.map((e) => [e.eventId, e.level]));
    assert.equal(byId.get("evt-http-500"), "ERROR");
    assert.equal(byId.get("evt-biz-301"), "ERROR");
    assert.equal(byId.get("evt-transport"), "ERROR");
    assert.equal(byId.get("evt-ok-200"), "INFO");
  });
});
