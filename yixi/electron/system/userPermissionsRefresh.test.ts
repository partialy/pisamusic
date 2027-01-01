import { describe, expect, it, vi } from "vitest";
import { createUserPermissionsRefresh } from "./userPermissionsRefresh";

function fixture() {
  let identity = { revision: 1, attempt: 1, token: "account-a" };
  let complete!: (data: { kl_auto: boolean }) => void;
  const publish = vi.fn();
  const request = vi.fn(() => new Promise<{ kl_auto: boolean }>((resolve) => { complete = resolve; }));
  const refresh = createUserPermissionsRefresh({
    readIdentity: () => identity,
    isOnline: () => true,
    request,
    publish,
    onError: vi.fn(),
  });
  return {
    publish,
    request,
    refresh,
    deny: () => complete({ kl_auto: false }),
    switchAccount: () => { identity = { revision: 2, attempt: 2, token: "account-b" }; },
    startLogin: () => { identity = { ...identity, attempt: 2 }; },
  };
}

describe("实时权限刷新", () => {
  it.each(["switchAccount", "startLogin"] as const)("身份变更（%s）后丢弃旧账号的拒绝结果", async (change) => {
    const state = fixture();
    const old = state.refresh();
    await Promise.resolve();
    state[change]();
    state.deny();
    expect(await old).toBeNull();
    expect(state.publish).not.toHaveBeenCalled();
  });

  it("同一会话合并请求并仅处理一次明确撤权", async () => {
    const state = fixture();
    const regular = state.refresh();
    const live = state.refresh();
    expect(live).toBe(regular);
    await Promise.resolve();
    state.deny();
    await expect(live).resolves.toEqual({ kl_auto: false });
    expect(state.request).toHaveBeenCalledOnce();
    expect(state.publish).toHaveBeenCalledExactlyOnceWith({ kl_auto: false }, true);
  });
});
