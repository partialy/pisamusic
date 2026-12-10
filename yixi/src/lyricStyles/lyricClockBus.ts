import type { InjectionKey } from "vue";

export type LyricClockListener = (timeMs: number) => void;

/**
 * 命令式歌词高频时钟总线：
 * 将逐帧播放时间戳（60–120 FPS）从 CommonLyric.vue 模板的 v-for 列表中彻底剥离，
 * 仅向当前激活的 1–2 个歌词行组件直接推送时间戳触发 Canvas 重绘，消除整列表 VNode diff。
 */
export class LyricClockBus {
  private listeners = new Set<LyricClockListener>();
  private currentTimeMs: number;

  constructor(initialTimeMs = 0) {
    this.currentTimeMs = initialTimeMs;
  }

  getTimeMs(): number {
    return this.currentTimeMs;
  }

  get subscriberCount(): number {
    return this.listeners.size;
  }

  emit(timeMs: number): void {
    this.currentTimeMs = timeMs;
    for (const listener of this.listeners) {
      listener(timeMs);
    }
  }

  subscribe(listener: LyricClockListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }
}

export const LYRIC_CLOCK_KEY: InjectionKey<LyricClockBus> = Symbol("yixi-lyric-clock-bus");
