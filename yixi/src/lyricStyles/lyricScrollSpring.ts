export interface LyricV2ScrollConfig {
  stiffness: number;
  damping: number;
  coupling: number;
  distanceFalloff: number;
  minResponse: number;
  scrollDurationMs: number;
  upwardDamping: number;
  upwardDirectFollow: number;
  upwardFollowDecay: number;
  upwardMinFollow: number;
  maxUpwardSqueeze: number;
}

const DEFAULT_CONFIG: LyricV2ScrollConfig = {
  stiffness: 100,
  damping: 12,
  coupling: 0.65,
  distanceFalloff: 0.25,
  minResponse: 0.35,
  scrollDurationMs: 650,
  upwardDamping: 14,
  upwardDirectFollow: 0.72,
  upwardFollowDecay: 0.14,
  upwardMinFollow: 0.25,
  maxUpwardSqueeze: 0.28,
};

const SUBSTEP_SEC = 1 / 240;
const MAX_STEP_SEC = 0.05;
const POS_EPSILON = 0.25;
const VEL_EPSILON = 1.0;

/**
 * 标准 Material FastOutSlowIn 三次贝塞尔曲线 (0.4, 0.0, 0.2, 1.0)。
 */
function fastOutSlowIn(fraction: number): number {
  if (fraction <= 0) return 0;
  if (fraction >= 1) return 1;
  const u = solveBezierT(fraction);
  const inv = 1 - u;
  return 3 * inv * u * u + u * u * u;
}

function evalCubicX(u: number): number {
  const inv = 1 - u;
  return 3 * inv * inv * u * 0.4 + 3 * inv * u * u * 0.2 + u * u * u;
}

function evalCubicDX(u: number): number {
  const inv = 1 - u;
  return 3 * inv * inv * 0.4 + 6 * inv * u * (0.2 - 0.4) + 3 * u * u * 0.8;
}

function solveBezierT(targetX: number): number {
  let u = targetX;
  for (let i = 0; i < 6; i++) {
    const err = evalCubicX(u) - targetX;
    if (Math.abs(err) < 1e-5) return u;
    const d = evalCubicDX(u);
    if (Math.abs(d) < 1e-5) break;
    u = Math.max(0, Math.min(1, u - err / d));
  }
  let lo = 0;
  let hi = 1;
  for (let i = 0; i < 12; i++) {
    const mid = (lo + hi) * 0.5;
    if (evalCubicX(mid) < targetX) lo = mid;
    else hi = mid;
  }
  return (lo + hi) * 0.5;
}

/**
 * 1:1 复刻 Accompanist v2 `LyricsFollowRetargetSpec`：
 * 连续换行时叠加三次多项式速度修正项，保持瞬时速度零顿挫，同时终点精确归位。
 */
class LyricFollowRetargetCurve {
  active = false;
  currentValue = 0;
  currentVelocity = 0;
  targetValue = 0;

  private initialValue = 0;
  private elapsedSec = 0;
  private readonly durationSec: number;
  private velocityCorrection = 0;

  constructor(durationMs: number) {
    this.durationSec = Math.max(1, durationMs) / 1000;
  }

  snapTo(value: number) {
    this.active = false;
    this.initialValue = value;
    this.targetValue = value;
    this.currentValue = value;
    this.currentVelocity = 0;
    this.elapsedSec = 0;
    this.velocityCorrection = 0;
  }

  start(from: number, to: number, incomingVelocity: number) {
    this.initialValue = from;
    this.targetValue = to;
    this.currentValue = from;
    this.elapsedSec = 0;
    if (Math.abs(to - from) < 1e-3 && Math.abs(incomingVelocity) < 1e-2) {
      this.snapTo(to);
      return;
    }
    const sampleDt = Math.min(0.001, this.durationSec);
    const span = to - from;
    const nativeStartVel = sampleDt > 0
      ? (span * fastOutSlowIn(Math.min(1, sampleDt / this.durationSec))) / sampleDt
      : 0;
    this.velocityCorrection = incomingVelocity - nativeStartVel;
    this.currentVelocity = incomingVelocity;
    this.active = true;
  }

  step(dtSec: number): boolean {
    if (!this.active) return false;
    if (dtSec <= 0) return true;
    this.elapsedSec += dtSec;
    const t = Math.max(0, Math.min(1, this.elapsedSec / this.durationSec));
    if (t >= 1) {
      this.currentValue = this.targetValue;
      this.currentVelocity = 0;
      this.active = false;
      return false;
    }
    const span = this.targetValue - this.initialValue;
    const oneMinusT = 1 - t;
    this.currentValue =
      this.initialValue +
      span * fastOutSlowIn(t) +
      this.velocityCorrection * this.durationSec * t * oneMinusT * oneMinusT;

    const nativeVel = this.estimateNativeVelocity(t, span);
    this.currentVelocity = nativeVel + this.velocityCorrection * oneMinusT * (1 - 3 * t);
    return true;
  }

  private estimateNativeVelocity(t: number, span: number): number {
    const eps = 0.001;
    const t0 = Math.max(0, t - eps);
    const t1 = Math.min(1, t + eps);
    const dt = (t1 - t0) * this.durationSec;
    if (dt <= 0) return 0;
    return ((fastOutSlowIn(t1) - fastOutSlowIn(t0)) * span) / dt;
  }
}

interface RetainedRow {
  element: HTMLElement;
  top: number;
  height: number;
  pos: number;
  vel: number;
}

/**
 * 移植自 Accompanist v2 的桌面端像素空间耦合弹簧链滚动控制器：
 * - 焦点行按 650ms FastOutSlowIn 领跑（带三次多项式连续 Retargeting）；
 * - 下方待唱行以 240Hz 耦合弹簧链（coupling = 0.65）逐行波浪跟随；
 * - 上方已唱行按距离递减直推并向上耦合挤压传递（带防重叠护栏）。
 */
export class LyricScrollCascade {
  private readonly config: LyricV2ScrollConfig;
  private readonly followCurve: LyricFollowRetargetCurve;

  private retained: RetainedRow[] = [];
  private rowStateMap = new Map<HTMLElement, { top: number; pos: number; vel: number }>();
  private stiffnessTable: number[] = [];
  private dampingTable: number[] = [];
  private upwardDampingTable: number[] = [];

  private initialized = false;
  private base = 0;
  private actualScrollTop = 0;
  private focus = -1;
  private viewportLimit = 720;
  private chainActive = false;

  constructor(config: Partial<LyricV2ScrollConfig> = {}) {
    this.config = { ...DEFAULT_CONFIG, ...config };
    this.followCurve = new LyricFollowRetargetCurve(this.config.scrollDurationMs);
  }

  get isActive(): boolean {
    return this.followCurve.active || this.chainActive;
  }

  align(
    wrapper: HTMLElement,
    viewport: HTMLElement,
    scrollTop: number,
    snap: boolean,
    focusRow?: HTMLElement | null,
  ) {
    const previousScrollTop = viewport.scrollTop;
    const height = viewport.clientHeight;
    this.viewportLimit = Math.max(240, height * 1.5);

    const children = Array.from(wrapper.children, (element) => {
      const row = element as HTMLElement;
      return { element: row, top: row.offsetTop, height: row.offsetHeight };
    });

    viewport.scrollTop = scrollTop;
    this.actualScrollTop = viewport.scrollTop;

    if (children.length === 0) {
      this.reset();
      return;
    }

    const focusGlobalIndex = this.resolveFocusIndex(children, focusRow, this.actualScrollTop);

    if (snap || !this.initialized) {
      if (snap) {
        this.clearAllTranslates(children);
        this.initialized = true;
        this.base = this.actualScrollTop;
        this.focus = focusGlobalIndex;
        this.followCurve.snapTo(this.actualScrollTop);
        this.chainActive = false;
        this.retained = [];
        this.rowStateMap.clear();
        for (const item of children) {
          this.rowStateMap.set(item.element, {
            top: item.top,
            pos: this.actualScrollTop,
            vel: 0,
          });
        }
        return;
      }
      this.initialized = true;
      this.base = previousScrollTop;
      this.focus = focusGlobalIndex;
      this.followCurve.snapTo(previousScrollTop);
    }

    this.ensureTables(children.length);

    const minWindow = Math.min(this.base, this.actualScrollTop) - height * 0.8;
    const maxWindow = Math.max(this.base, this.actualScrollTop) + height * 1.8;
    let retainStart = focusGlobalIndex;
    let retainEnd = focusGlobalIndex;
    for (let i = 0; i < children.length; i++) {
      const item = children[i];
      if (item.top + item.height >= minWindow && item.top <= maxWindow) {
        if (i < retainStart) retainStart = i;
        if (i > retainEnd) retainEnd = i;
      }
    }
    retainStart = Math.max(0, Math.min(retainStart, focusGlobalIndex));
    retainEnd = Math.min(children.length - 1, Math.max(retainEnd, focusGlobalIndex));

    const nextRetained: RetainedRow[] = [];
    const nextStateMap = new Map<HTMLElement, { top: number; pos: number; vel: number }>();

    for (let i = 0; i < children.length; i++) {
      const item = children[i];
      if (i < retainStart || i > retainEnd) {
        item.element.style.translate = "";
        continue;
      }
      const prev = this.rowStateMap.get(item.element);
      const pos = prev ? prev.pos + (item.top - prev.top) : this.base;
      const vel = prev ? prev.vel : 0;
      const entry: RetainedRow = {
        element: item.element,
        top: item.top,
        height: item.height,
        pos,
        vel,
      };
      nextRetained.push(entry);
      nextStateMap.set(item.element, { top: item.top, pos, vel });
    }

    const oldFocusLocal = this.focus - retainStart;
    const newFocusLocal = focusGlobalIndex - retainStart;
    const scrollVel = this.followCurve.active ? this.followCurve.currentVelocity : 0;

    this.retained = nextRetained;
    this.rowStateMap = nextStateMap;

    if (this.focus !== focusGlobalIndex && scrollVel !== 0) {
      for (let i = 0; i < this.retained.length; i++) {
        const oldShare = this.directFollowShare(i, oldFocusLocal);
        const newShare = this.directFollowShare(i, newFocusLocal);
        if (oldShare !== newShare) {
          this.retained[i].vel += (oldShare - newShare) * scrollVel;
          if (Math.abs(this.retained[i].vel) > VEL_EPSILON) {
            this.chainActive = true;
          }
        }
      }
    }
    this.focus = focusGlobalIndex;
    this.retainedFocusLocal = newFocusLocal;

    const targetChanged = Math.abs(this.actualScrollTop - this.followCurve.targetValue) > 0.25;
    const needStart =
      targetChanged || (!this.followCurve.active && Math.abs(this.actualScrollTop - this.base) > 0.25);
    if (needStart) {
      this.followCurve.start(this.base, this.actualScrollTop, scrollVel);
    }

    this.syncRowTransforms();
  }

  private retainedFocusLocal = 0;

  step(deltaMs: number) {
    if (!this.isActive || deltaMs <= 0) return;
    const dtSec = Math.min(MAX_STEP_SEC, Math.max(0, deltaMs) / 1000);

    if (this.followCurve.active) {
      this.followCurve.step(dtSec);
      this.followScrollTo(this.followCurve.currentValue);
    }

    if (this.chainActive && this.retained.length > 0) {
      this.advanceChain(dtSec);
    }

    this.syncRowTransforms();
  }

  interrupt(viewport: HTMLElement, anchorRow: HTMLElement | null | undefined) {
    if (anchorRow) {
      const entry = this.retained.find((item) => item.element === anchorRow);
      if (entry) {
        viewport.scrollTop -= this.actualScrollTop - entry.pos;
      }
    }
    this.reset();
  }

  reset() {
    for (const row of this.retained) {
      row.element.style.translate = "";
    }
    this.retained = [];
    this.rowStateMap.clear();
    this.followCurve.snapTo(0);
    this.initialized = false;
    this.base = 0;
    this.actualScrollTop = 0;
    this.focus = -1;
    this.retainedFocusLocal = 0;
    this.chainActive = false;
  }

  private resolveFocusIndex(
    children: Array<{ element: HTMLElement; top: number; height: number }>,
    focusRow: HTMLElement | null | undefined,
    scrollTop: number,
  ): number {
    if (focusRow) {
      const idx = children.findIndex((item) => item.element === focusRow);
      if (idx >= 0) return idx;
    }
    let bestIdx = 0;
    let bestDist = Infinity;
    for (let i = 0; i < children.length; i++) {
      const dist = Math.abs(children[i].top - scrollTop);
      if (dist < bestDist) {
        bestDist = dist;
        bestIdx = i;
      }
    }
    return bestIdx;
  }

  private ensureTables(count: number) {
    if (this.stiffnessTable.length >= count + 1) return;
    const len = count + 1;
    this.stiffnessTable = new Array(len);
    this.dampingTable = new Array(len);
    this.upwardDampingTable = new Array(len);
    for (let d = 0; d < len; d++) {
      const response = Math.max(
        this.config.minResponse,
        Math.min(1, 1 - d * this.config.distanceFalloff),
      );
      const responsePow = Math.pow(response, 0.3);
      this.stiffnessTable[d] = this.config.stiffness * response;
      this.dampingTable[d] = this.config.damping * responsePow;
      this.upwardDampingTable[d] = this.config.upwardDamping * responsePow;
    }
  }

  private directFollowShare(localIndex: number, focusLocal: number): number {
    if (localIndex === focusLocal) return 1;
    if (localIndex > focusLocal) return 0;
    const distance = focusLocal - localIndex;
    return Math.max(
      this.config.upwardMinFollow,
      this.config.upwardDirectFollow - (distance - 1) * this.config.upwardFollowDecay,
    );
  }

  private followScrollTo(position: number) {
    const delta = position - this.base;
    if (delta === 0) return;
    this.base = position;
    let moving = false;
    for (let i = 0; i < this.retained.length; i++) {
      const row = this.retained[i];
      const share = this.directFollowShare(i, this.retainedFocusLocal);
      if (share !== 0) {
        row.pos += delta * share;
      }
      const offset = Math.max(-this.viewportLimit, Math.min(this.viewportLimit, this.base - row.pos));
      row.pos = this.base - offset;
      if (Math.abs(offset) > POS_EPSILON || Math.abs(row.vel) > VEL_EPSILON) {
        moving = true;
      }
    }
    if (moving) this.chainActive = true;
  }

  private advanceChain(dtSec: number) {
    const steps = Math.max(1, Math.ceil(dtSec / SUBSTEP_SEC));
    const step = dtSec / steps;
    const n = this.retained.length;
    const focusLocal = this.retainedFocusLocal;
    const hasFocus = focusLocal >= 0 && focusLocal < n;
    const belowStart = Math.max(0, focusLocal + 1);
    const aboveEnd = Math.min(n, focusLocal);
    const squeezeStart = Math.min(focusLocal - 1, n - 2);
    const maxDist = this.stiffnessTable.length - 1;

    for (let s = 0; s < steps; s++) {
      // 1) 下方待唱行：倒序耦合跟随
      for (let i = n - 1; i >= belowStart; i--) {
        const d = Math.min(maxDist, i - focusLocal);
        const neighbour = i > 0 ? this.retained[i - 1].pos - this.base : 0;
        const target = this.base + neighbour * this.config.coupling;
        this.integrateRow(this.retained[i], target, this.stiffnessTable[d], this.dampingTable[d], step);
      }
      // 2) 焦点行：吸收残留偏移
      if (hasFocus) {
        this.integrateRow(
          this.retained[focusLocal],
          this.base,
          this.stiffnessTable[0],
          this.dampingTable[0],
          step,
        );
      }
      // 3) 上方已唱行：向上耦合挤压传递
      for (let i = 0; i < aboveEnd; i++) {
        const d = Math.min(maxDist, focusLocal - i);
        const neighbour = i + 1 < n ? this.retained[i + 1].pos - this.base : 0;
        const target = this.base + neighbour * this.config.coupling;
        this.integrateRow(
          this.retained[i],
          target,
          this.stiffnessTable[d],
          this.upwardDampingTable[d],
          step,
        );
      }
      // 4) 上方防重叠护栏：基于真实 DOM 行距限制最大压缩比例
      for (let i = squeezeStart; i >= 0; i--) {
        const upper = this.retained[i];
        const lower = this.retained[i + 1];
        const nominalGap = Math.max(1, lower.top - upper.top);
        const minPos = lower.pos - nominalGap * this.config.maxUpwardSqueeze;
        if (upper.pos < minPos) {
          upper.pos = minPos;
          if (upper.vel < lower.vel) {
            upper.vel = lower.vel;
          }
        }
      }
    }

    let moving = false;
    for (let i = 0; i < n; i++) {
      const row = this.retained[i];
      if (Math.abs(row.pos - this.base) > POS_EPSILON || Math.abs(row.vel) > VEL_EPSILON) {
        moving = true;
        break;
      }
    }
    if (!moving) {
      for (let i = 0; i < n; i++) {
        this.retained[i].pos = this.base;
        this.retained[i].vel = 0;
      }
      this.chainActive = false;
    }
  }

  private integrateRow(row: RetainedRow, target: number, k: number, c: number, step: number) {
    const accel = -k * (row.pos - target) - c * row.vel;
    row.vel += accel * step;
    row.pos += row.vel * step;
    const disp = row.pos - this.base;
    if (Math.abs(disp) > this.viewportLimit) {
      row.pos = this.base + Math.max(-this.viewportLimit, Math.min(this.viewportLimit, disp));
      row.vel = 0;
    }
  }

  private syncRowTransforms() {
    const active = this.isActive;
    for (const row of this.retained) {
      const state = this.rowStateMap.get(row.element);
      if (state) {
        state.pos = row.pos;
        state.vel = row.vel;
      }
      const offset = this.actualScrollTop - row.pos;
      row.element.style.translate = active && Math.abs(offset) > 0.05 ? `0 ${offset.toFixed(2)}px` : "";
    }
  }

  private clearAllTranslates(children: Array<{ element: HTMLElement }>) {
    for (const item of children) {
      item.element.style.translate = "";
    }
  }
}
