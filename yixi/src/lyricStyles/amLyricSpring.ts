export interface SpringParams {
  mass: number;
  damping: number;
  stiffness: number;
  soft?: boolean;
}

export const POS_Y_SPRING_PARAMS: SpringParams = {
  mass: 1,
  damping: 16.5,
  stiffness: 100,
  soft: false,
};

export const SCALE_SPRING_PARAMS: SpringParams = {
  mass: 1,
  damping: 20,
  stiffness: 100,
  soft: false,
};

interface AnalyticSolver {
  position: (t: number) => number;
  velocity: (t: number) => number;
}

function createAnalyticSolver(
  from: number,
  velocity: number,
  to: number,
  params: SpringParams,
): AnalyticSolver {
  const mass = Math.max(0.001, params.mass);
  const stiffness = Math.max(0.001, params.stiffness);
  const damping = Math.max(0, params.damping);
  const delta = to - from;
  const zeta = damping / (2 * Math.sqrt(stiffness * mass));

  // 临界阻尼 / 过阻尼（soft 模式强制无回弹临界阻尼，对齐 AMLL）
  if (params.soft || zeta >= 1) {
    const omega = Math.sqrt(stiffness / mass);
    const c2 = omega * delta - velocity;
    return {
      position: (t: number) => {
        if (t <= 0) return from;
        return to - (delta + c2 * t) * Math.exp(-omega * t);
      },
      velocity: (t: number) => {
        if (t <= 0) return velocity;
        return -(c2 - omega * (delta + c2 * t)) * Math.exp(-omega * t);
      },
    };
  }

  // 欠阻尼解析解及精确导数（消除数值微分误差）
  const omegaD = Math.sqrt(4 * mass * stiffness - damping * damping) / (2 * mass);
  const decay = damping / (2 * mass);
  const c2 = (decay * delta - velocity) / omegaD;
  return {
    position: (t: number) => {
      if (t <= 0) return from;
      const e = Math.exp(-decay * t);
      return to - (Math.cos(omegaD * t) * delta + Math.sin(omegaD * t) * c2) * e;
    },
    velocity: (t: number) => {
      if (t <= 0) return velocity;
      const e = Math.exp(-decay * t);
      const cos = Math.cos(omegaD * t);
      const sin = Math.sin(omegaD * t);
      const term = cos * delta + sin * c2;
      const dTerm = -omegaD * sin * delta + omegaD * cos * c2;
      return -(dTerm - decay * term) * e;
    },
  };
}

/**
 * 闭式解析弹簧（对齐 AMLL `Spring`），支持延迟队列与连续换目标速度继承。
 */
export class AnalyticSpring {
  private currentPosition: number;
  private targetPosition: number;
  private currentTime = 0;
  private params: SpringParams;
  private solver: AnalyticSolver;
  private queuePosition: { time: number; position: number } | undefined;
  private settled = true;
  private readonly posEps: number;
  private readonly velEps: number;

  constructor(
    initialPosition = 0,
    params: SpringParams = POS_Y_SPRING_PARAMS,
    posEps = 0.05,
    velEps = 0.25,
  ) {
    this.currentPosition = initialPosition;
    this.targetPosition = initialPosition;
    this.params = { ...params };
    this.posEps = posEps;
    this.velEps = velEps;
    this.solver = {
      position: () => this.targetPosition,
      velocity: () => 0,
    };
  }

  private resetSolver(): void {
    const currentVel = this.settled ? 0 : this.solver.velocity(this.currentTime);
    this.currentTime = 0;
    this.solver = createAnalyticSolver(
      this.currentPosition,
      currentVel,
      this.targetPosition,
      this.params,
    );
    this.settled = false;
  }

  isSettled(): boolean {
    return this.settled && this.queuePosition === undefined;
  }

  getCurrentPosition(): number {
    return this.currentPosition;
  }

  getTargetPosition(): number {
    return this.targetPosition;
  }

  getCurrentVelocity(): number {
    return this.settled ? 0 : this.solver.velocity(this.currentTime);
  }

  setPosition(position: number): void {
    this.queuePosition = undefined;
    this.targetPosition = position;
    this.currentPosition = position;
    this.currentTime = 0;
    this.settled = true;
    this.solver = {
      position: () => this.targetPosition,
      velocity: () => 0,
    };
  }

  updateParams(params: Partial<SpringParams>): void {
    this.params = { ...this.params, ...params };
    if (!this.settled) {
      this.resetSolver();
    }
  }

  setTargetPosition(targetPosition: number, delaySec = 0): void {
    const safeDelay = Number.isFinite(delaySec) && delaySec > 0 ? delaySec : 0;
    if (safeDelay > 0) {
      // 如果目标值没变且已在收敛或已指向同一位置，避免多余延迟抖动
      if (
        this.queuePosition === undefined &&
        Math.abs(targetPosition - this.targetPosition) <= this.posEps
      ) {
        return;
      }
      this.queuePosition = { time: safeDelay, position: targetPosition };
      this.settled = false;
      return;
    }

    const hadQueue = this.queuePosition !== undefined;
    this.queuePosition = undefined;
    if (!hadQueue && Math.abs(targetPosition - this.targetPosition) <= this.posEps) {
      return;
    }
    this.targetPosition = targetPosition;
    if (
      Math.abs(this.targetPosition - this.currentPosition) <= this.posEps &&
      Math.abs(this.getCurrentVelocity()) <= this.velEps
    ) {
      this.setPosition(this.targetPosition);
      return;
    }
    this.resetSolver();
  }

  update(dtSec: number): boolean {
    if (this.isSettled()) return false;
    const step = Number.isFinite(dtSec) && dtSec > 0 ? Math.min(dtSec, 0.05) : 0;

    if (this.queuePosition) {
      this.queuePosition.time -= step;
      if (this.queuePosition.time <= 0) {
        const nextPos = this.queuePosition.position;
        this.queuePosition = undefined;
        this.targetPosition = nextPos;
        this.resetSolver();
      }
    }

    if (!this.settled) {
      this.currentTime += step;
      this.currentPosition = this.solver.position(this.currentTime);
      const vel = this.solver.velocity(this.currentTime);
      if (
        this.queuePosition === undefined &&
        Math.abs(this.targetPosition - this.currentPosition) <= this.posEps &&
        Math.abs(vel) <= this.velEps
      ) {
        this.setPosition(this.targetPosition);
      }
    }

    return !this.isSettled();
  }
}

export interface LyricLayoutInterlude {
  nextLineIndex: number;
  height: number;
}

export interface LyricViewportCalcOptions {
  viewportHeight: number;
  alignPosition: number;
  alignAnchor: "top" | "center" | "bottom";
  targetIndex: number;
  activeIndex: number;
  scrollOffset: number;
  isUserScrolling: boolean;
  enableScale: boolean;
  interlude?: LyricLayoutInterlude | null;
  force: boolean;
}

export interface LyricRowSnapshot {
  y: number;
  scale: number;
  visible: boolean;
}

interface RowSpringState {
  posY: AnalyticSpring;
  scale: AnalyticSpring;
}

const DEFAULT_ROW_GAP = 16;
const INACTIVE_SCALE = 0.95;
const WAVE_BASE_DELAY_SEC = 0.05;
const WAVE_MAX_DELAY_SEC = 0.45;
const WAVE_DELAY_DECAY = 1.2;

/**
 * 对齐 AMLL 的纯数学绝对定位与波浪弹簧布局引擎：
 * 所有排版基于缓存行高完成，零 DOM 读取；静止后 isActive 为 false 便于完全停掉 rAF。
 */
export class LyricViewportLayoutEngine {
  private heights: number[] = [];
  private rows: RowSpringState[] = [];
  private viewportHeight = 0;
  private rowGap: number;
  private scrollOffset = 0;
  private scrollBoundary: [number, number] = [0, 0];
  private interludeY = new AnalyticSpring(0, POS_Y_SPRING_PARAMS);
  private interludeVisible = false;
  private interludeHeight = 0;
  private active = false;

  constructor(rowGap = DEFAULT_ROW_GAP) {
    this.rowGap = rowGap;
  }

  get isActive(): boolean {
    return this.active;
  }

  get rowCount(): number {
    return this.rows.length;
  }

  getScrollBoundary(): [number, number] {
    return [this.scrollBoundary[0], this.scrollBoundary[1]];
  }

  getScrollOffset(): number {
    return this.scrollOffset;
  }

  setRowGap(gap: number): void {
    this.rowGap = Math.max(0, gap);
  }

  setRowCount(count: number): void {
    const safeCount = Math.max(0, Math.floor(count));
    if (safeCount === this.rows.length) return;
    this.heights = new Array(safeCount).fill(0);
    this.rows = Array.from({ length: safeCount }, () => ({
      posY: new AnalyticSpring(0, POS_Y_SPRING_PARAMS, 0.05, 0.25),
      scale: new AnalyticSpring(1, SCALE_SPRING_PARAMS, 0.0005, 0.005),
    }));
    this.active = false;
    this.interludeVisible = false;
    this.scrollOffset = 0;
    this.scrollBoundary = [0, 0];
  }

  setHeights(heights: number[]): void {
    if (heights.length !== this.rows.length) {
      this.setRowCount(heights.length);
    }
    for (let i = 0; i < heights.length; i++) {
      this.heights[i] = Math.max(0, Number.isFinite(heights[i]) ? heights[i] : 0);
    }
  }

  getRowHeight(index: number): number {
    return this.heights[index] ?? 0;
  }

  /**
   * 单行高度增量更新（例如特效 Canvas 测量完毕），变化 <= 0.5px 时忽略。
   */
  updateRowHeight(index: number, height: number): boolean {
    if (index < 0 || index >= this.heights.length) return false;
    const next = Math.max(0, Number.isFinite(height) ? height : 0);
    if (Math.abs(next - this.heights[index]) <= 0.5) return false;
    this.heights[index] = next;
    return true;
  }

  clampScrollOffset(offset: number): number {
    const [min, max] = this.scrollBoundary;
    return Math.max(min, Math.min(max, Number.isFinite(offset) ? offset : 0));
  }

  calcLayout(options: LyricViewportCalcOptions): void {
    const {
      viewportHeight,
      alignPosition,
      alignAnchor,
      targetIndex,
      activeIndex,
      scrollOffset,
      isUserScrolling,
      enableScale,
      interlude,
      force,
    } = options;

    this.viewportHeight = Math.max(0, viewportHeight);
    this.scrollOffset = scrollOffset;

    const count = this.rows.length;
    if (count === 0) {
      this.scrollBoundary = [0, 0];
      this.interludeVisible = false;
      this.active = false;
      return;
    }

    const safeTarget = Math.max(0, Math.min(count - 1, targetIndex));
    const hasInterlude = Boolean(interlude && interlude.height > 0 && interlude.nextLineIndex >= 0 && interlude.nextLineIndex < count);
    this.interludeVisible = hasInterlude;
    this.interludeHeight = hasInterlude ? interlude!.height : 0;

    // 计算每一行相对于第 0 行顶部的累加偏移（不含 scrollOffset 与视口锚点）
    let beforeTarget = 0;
    for (let i = 0; i < safeTarget; i++) {
      if (hasInterlude && i === interlude!.nextLineIndex) {
        beforeTarget += this.interludeHeight + this.rowGap;
      }
      beforeTarget += this.heights[i] + this.rowGap;
    }

    // 间奏灯处于目标行上方且当前没有激活行时，把间奏灯作为对齐焦点
    const alignToInterlude = hasInterlude && activeIndex === -1 && safeTarget === interlude!.nextLineIndex;
    const targetSpanHeight = alignToInterlude
      ? this.interludeHeight
      : this.heights[safeTarget];

    let curPos = -scrollOffset - beforeTarget + this.viewportHeight * alignPosition;
    if (alignAnchor === "center") {
      curPos -= targetSpanHeight * 0.5;
    } else if (alignAnchor === "bottom") {
      curPos -= targetSpanHeight;
    }

    // 计算 scrollOffset 可滚动边界（对齐 AMLL）
    let totalBeforeLast = 0;
    for (let i = 0; i < count - 1; i++) {
      totalBeforeLast += this.heights[i] + this.rowGap;
    }
    if (hasInterlude) {
      totalBeforeLast += this.interludeHeight + this.rowGap;
    }
    const minOffset = beforeTarget === 0 ? 0 : -beforeTarget;
    const maxOffset = Math.max(minOffset, totalBeforeLast - beforeTarget);
    this.scrollBoundary = [minOffset, maxOffset];

    const inactiveScale = enableScale && !isUserScrolling ? INACTIVE_SCALE : 1;
    const overscan = this.getOverscanPx();
    let delay = 0;
    let baseDelay = WAVE_BASE_DELAY_SEC;
    let anyMoving = false;

    for (let i = 0; i < count; i++) {
      const row = this.rows[i];
      const rowH = this.heights[i];

      if (hasInterlude && i === interlude!.nextLineIndex) {
        const targetDotsY = curPos;
        if (force) {
          this.interludeY.setPosition(targetDotsY);
        } else {
          this.interludeY.setTargetPosition(targetDotsY, isUserScrolling ? 0 : Math.min(delay, WAVE_MAX_DELAY_SEC));
          if (!this.interludeY.isSettled()) anyMoving = true;
        }
        curPos += this.interludeHeight + this.rowGap;
      }

      const targetScale = isUserScrolling || i === activeIndex ? 1 : inactiveScale;
      if (force) {
        row.posY.setPosition(curPos);
        row.scale.setPosition(targetScale);
      } else {
        const prevY = row.posY.getCurrentPosition();
        const prevOffscreen = prevY + rowH < -overscan || prevY > this.viewportHeight + overscan;
        const nextOffscreen = curPos + rowH < -overscan || curPos > this.viewportHeight + overscan;
        if (prevOffscreen && nextOffscreen) {
          // 始终处于视口外（含 overscan）的行直接吸附到位，避免无意义的离屏弹簧解算
          row.posY.setPosition(curPos);
          row.scale.setPosition(targetScale);
        } else {
          const rowDelay = isUserScrolling ? 0 : Math.min(delay, WAVE_MAX_DELAY_SEC);
          row.posY.setTargetPosition(curPos, rowDelay);
          row.scale.setTargetPosition(targetScale, 0);
          if (!row.posY.isSettled() || !row.scale.isSettled()) {
            anyMoving = true;
          }
        }
      }

      if (i >= safeTarget && curPos >= 0) {
        delay += baseDelay;
        baseDelay /= WAVE_DELAY_DECAY;
      }

      curPos += rowH + this.rowGap;
    }

    this.active = anyMoving;
  }

  step(dtSec: number): boolean {
    if (!this.active) return false;
    let anyMoving = false;
    if (this.interludeVisible && this.interludeY.update(dtSec)) {
      anyMoving = true;
    }
    for (let i = 0; i < this.rows.length; i++) {
      const row = this.rows[i];
      const yMoving = row.posY.update(dtSec);
      const sMoving = row.scale.update(dtSec);
      if (yMoving || sMoving) {
        anyMoving = true;
      }
    }
    this.active = anyMoving;
    return anyMoving;
  }

  getOverscanPx(): number {
    return Math.max(180, this.viewportHeight * 0.35);
  }

  getViewportHeight(): number {
    return this.viewportHeight;
  }

  getRowY(index: number): number {
    const row = this.rows[index];
    return row ? row.posY.getCurrentPosition() : -10000;
  }

  getRowScale(index: number): number {
    const row = this.rows[index];
    return row ? row.scale.getCurrentPosition() : 1;
  }

  isInterludeVisible(): boolean {
    return this.interludeVisible;
  }

  getInterludeY(): number {
    return this.interludeY.getCurrentPosition();
  }

  getInterludeHeight(): number {
    return this.interludeHeight;
  }

  isRowInSight(index: number, overscanPx = this.getOverscanPx()): boolean {
    const row = this.rows[index];
    if (!row) return false;
    const top = row.posY.getCurrentPosition();
    const bottom = top + this.heights[index];
    return bottom >= -overscanPx && top <= this.viewportHeight + overscanPx;
  }

  getRowSnapshot(index: number, overscanPx = this.getOverscanPx()): LyricRowSnapshot {
    const row = this.rows[index];
    if (!row) return { y: -10000, scale: 1, visible: false };
    const y = row.posY.getCurrentPosition();
    const scale = row.scale.getCurrentPosition();
    const height = this.heights[index];
    const visible = y + height >= -overscanPx && y <= this.viewportHeight + overscanPx;
    return { y, scale, visible };
  }

  getInterludeSnapshot(): { y: number; visible: boolean } {
    if (!this.interludeVisible) return { y: -10000, visible: false };
    const y = this.interludeY.getCurrentPosition();
    const overscan = this.getOverscanPx();
    const visible = y + this.interludeHeight >= -overscan && y <= this.viewportHeight + overscan;
    return { y, visible };
  }

  reset(): void {
    this.active = false;
    this.scrollOffset = 0;
    this.interludeVisible = false;
    for (const row of this.rows) {
      row.posY.setPosition(0);
      row.scale.setPosition(1);
    }
    this.interludeY.setPosition(0);
  }
}
