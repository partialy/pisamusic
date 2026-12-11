import type { RouteLocationNormalized, RouteLocationRaw } from "vue-router";
import { useRedemptionDialog } from "../composables/useRedemptionDialog";

/** Returning false preserves the current view/history; a cold entry needs a real page. */
export function consumeLegacyRedemptionRoute(
  to: Pick<RouteLocationNormalized, "path">,
  from: Pick<RouteLocationNormalized, "path" | "name">,
  open = useRedemptionDialog().openRedemptionDialog,
): false | RouteLocationRaw | undefined {
  if (to.path !== "/redeem") return;
  open();
  if (from.name && from.path !== "/redeem") return false;
  return { path: "/", replace: true };
}
