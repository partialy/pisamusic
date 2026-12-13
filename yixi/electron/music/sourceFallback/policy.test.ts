import { expect, it } from "vitest";
import { buildRuleOrder, parsePlaybackSourcePolicySnapshot } from "./policy";

it("prefers the extended KL order over the legacy list", () => {
  const snapshot = parsePlaybackSourcePolicySnapshot({
    schemaVersion: 1,
    revision: 7,
    rules: {
      kg: {
        enabled: true,
        mode: "prefer",
        sources: ["kw", "wy", "qq"],
        sourcesWithKgLite: ["kg-lite", "kw", "wy", "qq"],
        minMatchScore: 0.85,
        maxDurationDiffSec: 5,
        searchLimit: 10,
        matchCacheTtlSec: 604800,
        negativeCacheTtlSec: 600,
      },
    },
  });
  const rule = snapshot.rules.kg;
  expect(rule && buildRuleOrder(rule)).toEqual(["kg-lite", "kw", "wy", "qq", "kg"]);
});
