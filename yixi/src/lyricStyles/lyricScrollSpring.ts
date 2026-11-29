const FREQUENCY = 15;
const DAMPING_RATIO = 0.8;
const DECAY_RATE = DAMPING_RATIO * FREQUENCY;
const DAMPED_FREQUENCY = FREQUENCY * Math.sqrt(1 - DAMPING_RATIO ** 2);
const INITIAL_ROW_DELAY_MS = 50;
const ROW_DELAY_FALLOFF = 1.2;

class LyricScrollSpring {
  private position = 0;
  private velocity = 0;
  private target = 0;
  private queuedTarget: number | undefined;
  private delayMs = 0;

  get currentPosition() {
    return this.position;
  }

  get isActive() {
    return this.queuedTarget !== undefined || this.isMoving;
  }

  private get isMoving() {
    return Math.abs(this.position - this.target) > 0.25 || Math.abs(this.velocity) > 4;
  }

  snapTo(position: number) {
    this.position = position;
    this.target = position;
    this.velocity = 0;
    this.queuedTarget = undefined;
    this.delayMs = 0;
  }

  setTarget(position: number, delayMs = 0) {
    if (position === (this.queuedTarget ?? this.target)) return;
    if (this.isMoving || delayMs <= 0 || position === this.target) {
      this.target = position;
      this.queuedTarget = undefined;
      return;
    }

    this.delayMs = this.queuedTarget === undefined ? delayMs : Math.min(this.delayMs, delayMs);
    this.queuedTarget = position;
  }

  step(deltaMs: number) {
    let stepMs = Math.max(0, deltaMs);
    if (this.queuedTarget !== undefined) {
      const waitMs = Math.min(stepMs, this.delayMs);
      this.delayMs -= waitMs;
      stepMs -= waitMs;
      if (this.delayMs > 0) return this.position;
      this.target = this.queuedTarget;
      this.queuedTarget = undefined;
    }

    const seconds = stepMs / 1000;
    const offset = this.position - this.target;
    const sineWeight = (this.velocity + DECAY_RATE * offset) / DAMPED_FREQUENCY;
    const phase = DAMPED_FREQUENCY * seconds;
    const sine = Math.sin(phase);
    const cosine = Math.cos(phase);
    const decay = Math.exp(-DECAY_RATE * seconds);
    const nextOffset = decay * (offset * cosine + sineWeight * sine);

    this.position = this.target + nextOffset;
    this.velocity = decay * DAMPED_FREQUENCY * (sineWeight * cosine - offset * sine) - DECAY_RATE * nextOffset;
    if (!this.isActive) this.snapTo(this.target);
    return this.position;
  }
}

interface MovingLyricRow {
  spring: LyricScrollSpring;
  targetTop: number;
}

export class LyricScrollCascade {
  private rowTops = new Map<HTMLElement, number>();
  private movingRows = new Map<HTMLElement, MovingLyricRow>();

  get isActive() {
    return this.movingRows.size > 0;
  }

  align(wrapper: HTMLElement, viewport: HTMLElement, scrollTop: number, snap: boolean) {
    const previousScrollTop = viewport.scrollTop;
    const height = viewport.clientHeight;
    const rows = Array.from(wrapper.children, (element) => {
      const row = element as HTMLElement;
      return { row, top: row.offsetTop, height: row.offsetHeight };
    });
    if (snap) this.reset();

    // 容器先对齐目标位置，再用每行的位移补偿保持原来的画面位置。
    viewport.scrollTop = scrollTop;
    const actualScrollTop = viewport.scrollTop;
    const nextTops = new Map<HTMLElement, number>();
    const nextMovingRows = new Map<HTMLElement, MovingLyricRow>();
    let delayMs = 0;
    let delayStepMs = INITIAL_ROW_DELAY_MS;

    for (const { row, top, height: rowHeight } of rows) {
      nextTops.set(row, top);
      if (snap) continue;

      const targetTop = top - actualScrollTop;
      let motion = this.movingRows.get(row);
      const previousTop = motion?.spring.currentPosition ?? (this.rowTops.get(row) ?? top) - previousScrollTop;
      const nearViewport = Math.min(previousTop, targetTop) <= height * 1.5 &&
        Math.max(previousTop, targetTop) + rowHeight >= -height * 0.5;
      if (nearViewport && (motion || Math.abs(previousTop - targetTop) > 0.25)) {
        if (!motion) {
          const spring = new LyricScrollSpring();
          spring.snapTo(previousTop);
          motion = { spring, targetTop };
        }
        motion.spring.setTarget(targetTop, targetTop + rowHeight >= 0 ? delayMs : 0);
        motion.targetTop = targetTop;
        this.drawRow(row, motion);
        if (motion.spring.isActive) nextMovingRows.set(row, motion);
      }
      if (targetTop + rowHeight >= 0) {
        delayMs += delayStepMs;
        delayStepMs /= ROW_DELAY_FALLOFF;
      }
    }

    for (const row of this.movingRows.keys()) {
      if (!nextMovingRows.has(row)) row.style.translate = "";
    }
    this.rowTops = nextTops;
    this.movingRows = nextMovingRows;
  }

  step(deltaMs: number) {
    for (const [row, motion] of this.movingRows) {
      motion.spring.step(deltaMs);
      this.drawRow(row, motion);
      if (!motion.spring.isActive) this.movingRows.delete(row);
    }
  }

  interrupt(viewport: HTMLElement, anchorRow: HTMLElement | null | undefined) {
    const anchor = anchorRow && this.movingRows.get(anchorRow);
    if (anchor) viewport.scrollTop -= anchor.spring.currentPosition - anchor.targetTop;
    this.reset();
  }

  reset() {
    for (const row of this.movingRows.keys()) row.style.translate = "";
    this.movingRows.clear();
    this.rowTops.clear();
  }

  private drawRow(row: HTMLElement, { spring, targetTop }: MovingLyricRow) {
    row.style.translate = spring.isActive ? `0 ${(spring.currentPosition - targetTop).toFixed(2)}px` : "";
  }
}
