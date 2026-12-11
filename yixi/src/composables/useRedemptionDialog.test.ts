import { describe, expect, it } from "vitest";
import { createRedemptionDialogState } from "./useRedemptionDialog";

describe("redemption modal flow", () => {
  it("deduplicates entry and waits for leave before switching panels", () => {
    const flow = createRedemptionDialogState();
    flow.openRedemptionDialog();
    const opened = flow.generation.value;
    flow.openRedemptionDialog();
    expect(flow.generation.value).toBe(opened);
    flow.switchPanel("rules");
    expect(flow.panel.value).toBe("code");
    expect(flow.visible.value).toBe(false);
    flow.openRedemptionDialog();
    flow.afterLeave("history");
    expect(flow.panel.value).toBe("code");
    flow.afterLeave("code");
    expect(flow.panel.value).toBe("rules");
    expect(flow.visible.value).toBe(true);
    flow.switchPanel("code");
    flow.afterLeave("rules");
    expect(flow.panel.value).toBe("code");
    expect(flow.generation.value).toBe(opened);
  });

  it("preserves the flow across login without resubmitting", () => {
    const flow = createRedemptionDialogState();
    flow.openRedemptionDialog();
    const opened = flow.generation.value;
    flow.switchPanel("login");
    flow.afterLeave("code");
    expect(flow.panel.value).toBe("login");
    flow.switchPanel("code");
    flow.afterLeave("login");
    expect(flow.panel.value).toBe("code");
    expect(flow.generation.value).toBe(opened);
    expect(flow.busy.value).toBe(false);
  });

  it("locks transitions and duplicate opens while submitting", () => {
    const flow = createRedemptionDialogState();
    flow.openRedemptionDialog();
    flow.busy.value = true;
    flow.closeRedemptionDialog();
    flow.switchPanel("history");
    flow.openRedemptionDialog();
    expect(flow.visible.value).toBe(true);
    expect(flow.panel.value).toBe("code");
    flow.busy.value = false;
    flow.closeRedemptionDialog();
    flow.afterLeave("code");
    expect(flow.panel.value).toBeNull();
  });

  it("invalidates late responses and pending child transitions on account switch", () => {
    const flow = createRedemptionDialogState();
    flow.openRedemptionDialog();
    const old = flow.generation.value;
    flow.switchPanel("history");
    flow.invalidate();
    expect(flow.generation.value).toBeGreaterThan(old);
    flow.afterLeave("code");
    expect(flow.panel.value).toBeNull();
    flow.openRedemptionDialog();
    expect(flow.generation.value).toBeGreaterThan(old + 1);
    expect(flow.panel.value).toBe("code");
    expect(flow.visible.value).toBe(true);
  });

  it("allows account invalidation even when a submission is locked", () => {
    const flow = createRedemptionDialogState();
    flow.openRedemptionDialog();
    flow.busy.value = true;
    const old = flow.generation.value;
    flow.invalidate();
    expect(flow.busy.value).toBe(false);
    expect(flow.generation.value).not.toBe(old);
    flow.afterLeave("code");
    expect(flow.panel.value).toBeNull();
  });
});
