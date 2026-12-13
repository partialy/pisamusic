import { describe, expect, it } from "vitest";
import { createMemoryHistory, createRouter, isNavigationFailure, NavigationFailureType } from "vue-router";
import { createRedemptionDialogState } from "../composables/useRedemptionDialog";
import { consumeLegacyRedemptionRoute } from "./redemptionRoute";

function setup() {
  const flow = createRedemptionDialogState();
  const component = {};
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: "/", name: "home", component },
    { path: "/discover", name: "discover", component },
    { path: "/redeem", name: "redemption", component },
  ] });
  router.beforeEach((to, from) => consumeLegacyRedemptionRoute(to, from, flow.openRedemptionDialog));
  return { router, flow };
}
describe("legacy redemption route", () => {
  it("opens the dialog without replacing the source route or its query", async () => {
    const { router, flow } = setup();
    await router.push("/discover?tab=1#anchor");
    expect(flow.panel.value).toBeNull();
    const result = await router.push("/redeem");
    expect(isNavigationFailure(result, NavigationFailureType.aborted)).toBe(true);
    expect(router.currentRoute.value.fullPath).toBe("/discover?tab=1#anchor");
    expect(flow.panel.value).toBe("code");
    const opened = flow.generation.value;
    await router.push("/redeem");
    expect(flow.generation.value).toBe(opened);
  });

  it("replaces a cold legacy route with home and opens once", async () => {
    const { router, flow } = setup();
    await router.push("/redeem");
    expect(router.currentRoute.value.path).toBe("/");
    expect(flow.panel.value).toBe("code");
    expect(flow.generation.value).toBe(1);
  });
});
