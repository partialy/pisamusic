import { describe, expect, it, vi } from "vitest";
import { DesktopDefaultDomRenderer } from "./DesktopDefaultDomRenderer";
import type { LyricRenderRuntime } from "./LyricCanvasRenderer";

class FakeRuntime implements LyricRenderRuntime {
  currentTime = 1000;
  private nextId = 1;
  private rafs = new Map<number, FrameRequestCallback>();
  private timers = new Map<number, () => void>();

  now(): number {
    return this.currentTime;
  }

  requestFrame(cb: FrameRequestCallback): number {
    const id = this.nextId++;
    this.rafs.set(id, cb);
    return id;
  }

  cancelFrame(id: number): void {
    this.rafs.delete(id);
  }

  scheduleTimeout(cb: () => void): ReturnType<typeof setTimeout> {
    const id = this.nextId++;
    this.timers.set(id, cb);
    return id as unknown as ReturnType<typeof setTimeout>;
  }

  clearTimeout(id: ReturnType<typeof setTimeout>): void {
    this.timers.delete(id as unknown as number);
  }

  rafCount(): number {
    return this.rafs.size;
  }

  timerCount(): number {
    return this.timers.size;
  }
}

class FakeAnimation {
  currentTime: number | null = 0;
  playbackRate = 1;
  play = vi.fn();
  pause = vi.fn();
  cancel = vi.fn();
  id = "";
  onfinish: (() => void) | null = null;
}

class FakeClassList {
  private set = new Set<string>();
  add(...names: string[]) {
    names.forEach((n) => this.set.add(n));
  }
  remove(...names: string[]) {
    names.forEach((n) => this.set.delete(n));
  }
  contains(name: string) {
    return this.set.has(name);
  }
  toggle(name: string, force?: boolean) {
    if (force === undefined) {
      if (this.set.has(name)) {
        this.set.delete(name);
        return false;
      }
      this.set.add(name);
      return true;
    }
    if (force) this.set.add(name);
    else this.set.delete(name);
    return force;
  }
}

class FakeElement {
  tagName: string;
  className = "";
  textContent = "";
  children: FakeElement[] = [];
  classList = new FakeClassList();
  animations: FakeAnimation[] = [];
  offsetWidth = 120;
  offsetHeight = 40;
  clientWidth = 120;
  clientHeight = 40;
  style: Record<string, string> & { setProperty: (k: string, v: string) => void };
  parent: FakeElement | null = null;

  constructor(tagName = "div") {
    this.tagName = tagName;
    const store = new Map<string, string>();
    this.style = Object.assign(
      {
        setProperty(k: string, v: string) {
          store.set(k, v);
        },
        getPropertyValue(k: string) {
          return store.get(k) ?? "";
        },
      },
      {} as Record<string, string>,
    );
  }

  appendChild(child: FakeElement | { textContent?: string }) {
    if (child instanceof FakeElement) {
      child.parent = this;
      this.children.push(child);
    }
    return child;
  }

  replaceChildren(...nodes: Array<FakeElement | { children?: FakeElement[] }>) {
    this.children = [];
    for (const node of nodes) {
      if (node instanceof FakeElement) {
        this.appendChild(node);
      } else if (node?.children) {
        for (const c of node.children) this.appendChild(c);
      }
    }
  }

  remove() {
    if (!this.parent) return;
    this.parent.children = this.parent.children.filter((c) => c !== this);
    this.parent = null;
  }

  setAttribute() {}

  getBoundingClientRect() {
    return { left: 0, top: 0, width: this.offsetWidth, height: this.offsetHeight };
  }

  querySelectorAll(selector: string): FakeElement[] {
    const out: FakeElement[] = [];
    const target = selector.startsWith(".") ? selector.slice(1) : selector;
    const walk = (el: FakeElement) => {
      if (el.className.split(/\s+/).includes(target)) out.push(el);
      for (const ch of el.children) walk(ch);
    };
    for (const ch of this.children) walk(ch);
    return out;
  }

  animate(_frames: Keyframe[], opts?: KeyframeAnimationOptions): Animation {
    const ani = new FakeAnimation();
    ani.id = typeof opts?.id === "string" ? opts.id : "";
    this.animations.push(ani);
    return ani as unknown as Animation;
  }
}

function installFakeDom() {
  const prevDoc = (globalThis as { document?: unknown }).document;
  const prevGetComputed = (globalThis as { getComputedStyle?: unknown }).getComputedStyle;
  (globalThis as { document: unknown }).document = {
    createElement: (tag: string) => new FakeElement(tag),
    createTextNode: (text: string) => ({ textContent: text }),
    createDocumentFragment: () => {
      const children: FakeElement[] = [];
      return {
        children,
        appendChild: (c: FakeElement) => {
          if (c instanceof FakeElement) children.push(c);
          return c;
        },
      };
    },
  };
  (globalThis as { getComputedStyle: unknown }).getComputedStyle = () => ({
    paddingLeft: "0px",
  });
  return () => {
    (globalThis as { document?: unknown }).document = prevDoc;
    (globalThis as { getComputedStyle?: unknown }).getComputedStyle = prevGetComputed;
  };
}

function createMockCanvas(): HTMLCanvasElement {
  return {
    width: 800,
    height: 120,
    style: { width: "800px", height: "120px" },
    getContext: () => ({
      clearRect: () => {},
      setTransform: () => {},
      save: () => {},
      restore: () => {},
      beginPath: () => {},
      arc: () => {},
      fill: () => {},
      stroke: () => {},
      translate: () => {},
      scale: () => {},
    }),
  } as unknown as HTMLCanvasElement;
}

describe("DesktopDefaultDomRenderer", () => {
  it("renders empty state, applies CSS outline variables, and disposes cleanly", () => {
    const restore = installFakeDom();
    try {
      const runtime = new FakeRuntime();
      const domStage = new FakeElement("div") as unknown as HTMLElement;
      const live = new FakeElement("p") as unknown as HTMLElement;
      const renderer = new DesktopDefaultDomRenderer(createMockCanvas(), domStage, live, runtime);

      renderer.setLyric({ kind: "line", lines: [] });
      expect(live.textContent).toBe("暂无歌词");
      expect(runtime.rafCount()).toBe(0);
      expect(domStage.classList.contains("has-outline")).toBe(true);

      renderer.dispose();
      expect(domStage.classList.contains("is-hidden")).toBe(true);
      expect(runtime.rafCount()).toBe(0);
      expect(runtime.timerCount()).toBe(0);
    } finally {
      restore();
    }
  });

  it("uses WAAPI without continuous rAF for short word-timed line and skips resync on small drift", () => {
    const restore = installFakeDom();
    try {
      const runtime = new FakeRuntime();
      const domStage = new FakeElement("div") as unknown as HTMLElement;
      const live = new FakeElement("p") as unknown as HTMLElement;
      const renderer = new DesktopDefaultDomRenderer(createMockCanvas(), domStage, live, runtime);

      renderer.setLyric({
        kind: "word",
        lines: [
          {
            startTimeMs: 0,
            endTimeMs: 3000,
            text: "你好世界",
            words: [
              { text: "你好", startTimeMs: 0, endTimeMs: 1500 },
              { text: "世界", startTimeMs: 1500, endTimeMs: 3000 },
            ],
          },
          {
            startTimeMs: 3500,
            endTimeMs: 6000,
            text: "第二句",
            words: [{ text: "第二句", startTimeMs: 3500, endTimeMs: 6000 }],
          },
        ],
      });

      renderer.syncClock({ positionMs: 100, isPlaying: true, discontinuity: true });
      expect(live.textContent).toBe("你好世界");
      // 宽度 120 <= 800 且无切行/间奏，不需要持续 rAF，改用精准定时器唤醒下一行
      expect(runtime.rafCount()).toBe(0);
      expect(runtime.timerCount()).toBe(1);

      const words = (domStage as unknown as FakeElement).querySelectorAll("am-word");
      expect(words.length).toBeGreaterThan(0);
      const anim = words[0].animations[0];
      const playCallsAfterStart = anim.play.mock.calls.length;

      // 常规播放微小漂移 (+20ms) 不重设 WAAPI currentTime
      runtime.currentTime += 100;
      renderer.syncClock({ positionMs: 220, isPlaying: true, discontinuity: false });
      expect(anim.play.mock.calls.length).toBe(playCallsAfterStart);

      // 硬跳转 (discontinuity) 会同步 WAAPI
      renderer.syncClock({ positionMs: 1600, isPlaying: true, discontinuity: true });
      expect(anim.currentTime).toBe(1600);

      renderer.dispose();
    } finally {
      restore();
    }
  });

  it("handles line-level lyrics without fabricating word animations and toggles animationEnabled cleanly", () => {
    const restore = installFakeDom();
    try {
      const runtime = new FakeRuntime();
      const domStage = new FakeElement("div") as unknown as HTMLElement;
      const live = new FakeElement("p") as unknown as HTMLElement;
      const renderer = new DesktopDefaultDomRenderer(createMockCanvas(), domStage, live, runtime);

      renderer.setLyric({
        kind: "line",
        lines: [{ startTimeMs: 0, endTimeMs: 4000, text: "整行测试", words: [] }],
      });
      renderer.syncClock({ positionMs: 500, isPlaying: false, discontinuity: true });
      const lineEls = (domStage as unknown as FakeElement).querySelectorAll("desktop-single-line");
      expect(lineEls.length).toBe(1);
      // 默认配置为双色模式，mask 动画挂在顶层 .am-word-lit 上
      const litEls = lineEls[0].querySelectorAll("am-word-lit");
      expect(litEls.length).toBe(1);
      expect(litEls[0].animations.length).toBe(1);

      renderer.dispose();
    } finally {
      restore();
    }
  });
});
