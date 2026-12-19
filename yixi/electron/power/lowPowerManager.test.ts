import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { LowPowerManager, type LowPowerWindowLike } from "./lowPowerManager";
import { AUTO_LOW_POWER_DELAY_MS } from "./lowPowerRules";

class FakeWindow implements LowPowerWindowLike {
  visible = true;
  minimized = false;
  destroyed = false;
  sent: Array<{ channel: string; args: unknown[] }> = [];
  private listeners = new Map<string, Set<() => void>>();

  isDestroyed(): boolean {
    return this.destroyed;
  }

  isVisible(): boolean {
    return this.visible;
  }

  isMinimized(): boolean {
    return this.minimized;
  }

  hide(): void {
    this.visible = false;
    this.emit("hide");
  }

  show(): void {
    this.visible = true;
    this.emit("show");
  }

  restore(): void {
    this.minimized = false;
    this.emit("restore");
  }

  focus(): void {}

  minimize(): void {
    this.minimized = true;
    this.emit("minimize");
  }

  on(event: string, listener: () => void): void {
    const set = this.listeners.get(event) ?? new Set();
    set.add(listener);
    this.listeners.set(event, set);
  }

  removeListener(event: string, listener: () => void): void {
    this.listeners.get(event)?.delete(listener);
  }

  emit(event: string): void {
    for (const fn of this.listeners.get(event) ?? []) {
      fn();
    }
  }

  webContents = {
    isDestroyed: () => this.destroyed,
    send: (channel: string, ...args: unknown[]) => {
      this.sent.push({ channel, args });
    },
  };
}

describe("LowPowerManager", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("enters low power automatically 10 minutes after minimize or hide when enabled", () => {
    const win = new FakeWindow();
    let persisted = { autoLowPowerOnMinimize: false };
    const changes: boolean[] = [];

    const manager = new LowPowerManager({
      getMainWindow: () => win,
      readSetting: () => persisted,
      writeSetting: (next) => {
        persisted = next;
      },
      onLowPowerChanged: (active) => {
        changes.push(active);
      },
    });

    manager.attachMainWindow(win);
    manager.setAutoLowPower(true);
    expect(persisted.autoLowPowerOnMinimize).toBe(true);

    // 最小化触发 10 分钟倒计时
    win.minimize();
    expect(manager.getState().active).toBe(false);
    expect(manager.getState().pendingUntilMs).not.toBeNull();

    // 9 分 59 秒时不触发
    vi.advanceTimersByTime(AUTO_LOW_POWER_DELAY_MS - 1000);
    expect(manager.getState().active).toBe(false);

    // 满 10 分钟进入自动低能耗（且不强行隐藏原本在任务栏最小化的窗口）
    vi.advanceTimersByTime(1000);
    expect(manager.getState()).toMatchObject({
      active: true,
      reason: "auto",
      pendingUntilMs: null,
    });
    expect(win.minimized).toBe(true);
    expect(win.visible).toBe(true);
    expect(changes).toEqual([true]);

    // 用户还原窗口时自动退出低能耗
    win.restore();
    expect(manager.getState()).toMatchObject({
      active: false,
      reason: null,
    });
    expect(changes).toEqual([true, false]);

    manager.dispose();
  });

  it("cancels pending auto low power if window restores or setting is turned off before 10 minutes", () => {
    const win = new FakeWindow();
    const manager = new LowPowerManager({
      getMainWindow: () => win,
      readSetting: () => ({ autoLowPowerOnMinimize: true }),
      writeSetting: () => {},
    });
    manager.attachMainWindow(win);

    // 隐藏到托盘开始计时，5 分钟后重新显示，计时取消
    win.hide();
    vi.advanceTimersByTime(5 * 60 * 1000);
    expect(manager.getState().pendingUntilMs).not.toBeNull();
    win.show();
    expect(manager.getState().pendingUntilMs).toBeNull();

    vi.advanceTimersByTime(AUTO_LOW_POWER_DELAY_MS);
    expect(manager.getState().active).toBe(false);

    // 再次最小化后关闭开关，立即取消计时
    win.minimize();
    expect(manager.getState().pendingUntilMs).not.toBeNull();
    manager.setAutoLowPower(false);
    expect(manager.getState().pendingUntilMs).toBeNull();
    vi.advanceTimersByTime(AUTO_LOW_POWER_DELAY_MS);
    expect(manager.getState().active).toBe(false);

    manager.dispose();
  });

  it("supports manual toggle from tray (hides window on enter and restores on exit)", () => {
    const win = new FakeWindow();
    const manager = new LowPowerManager({
      getMainWindow: () => win,
      readSetting: () => ({ autoLowPowerOnMinimize: true }),
      writeSetting: () => {},
    });
    manager.attachMainWindow(win);

    manager.toggleManual();
    expect(manager.getState()).toMatchObject({
      active: true,
      reason: "manual",
      pendingUntilMs: null,
    });
    expect(win.visible).toBe(false);

    // 确认进入手动低能耗后的 hide 事件不会再触发额外倒计时
    vi.advanceTimersByTime(AUTO_LOW_POWER_DELAY_MS);
    expect(manager.getState().pendingUntilMs).toBeNull();

    // 手动退出并恢复显示
    manager.toggleManual();
    expect(manager.getState().active).toBe(false);
    expect(win.visible).toBe(true);

    manager.dispose();
  });
});
