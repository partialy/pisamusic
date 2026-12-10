export interface StartupRefreshResult {
  refreshed: boolean;
  skipped?: boolean;
  blocked?: boolean;
  accountBanMessage?: string;
  reason?: string;
}

export function createStartupRefreshCoordinator() {
  let inFlight: Promise<StartupRefreshResult> | null = null;
  return (options: {
    localMode: boolean;
    reconnect: boolean;
    discover: () => Promise<unknown>;
    startup: (reconnect: boolean) => Promise<string | undefined>;
    isBlocked: (error: unknown) => boolean;
    onBlocked: (message: string) => void;
  }): Promise<StartupRefreshResult> => {
    if (options.localMode && !options.reconnect) return Promise.resolve({ refreshed: false, skipped: true });
    if (inFlight) return inFlight;
    const task = Promise.resolve().then(async (): Promise<StartupRefreshResult> => {
      try {
        if (options.localMode) await options.discover();
        const accountBanMessage = await options.startup(options.localMode);
        return { refreshed: true, accountBanMessage };
      } catch (error) {
        const reason = error instanceof Error ? error.message : "服务连接失败";
        const blocked = options.isBlocked(error);
        if (blocked && !options.localMode) options.onBlocked(reason);
        return { refreshed: false, blocked, reason };
      }
    }).finally(() => { inFlight = null; });
    inFlight = task;
    return task;
  };
}
