import { AnalyticSpring, type SpringParams } from "../../src/lyricStyles/amLyricSpring";

export interface LineTransitionState {
  oldLine: {
    y: number;
    alpha: number;
    scale: number;
  };
  newLine: {
    y: number;
    alpha: number;
    scale: number;
  };
}

export const LINE_TRANSITION_DURATION_MS = 240;

const OLD_LINE_EXIT_PARAMS: SpringParams = { mass: 1, damping: 24, stiffness: 150, soft: true };
const NEW_LINE_Y_PARAMS: SpringParams = { mass: 1, damping: 19, stiffness: 135, soft: false };
const NEW_LINE_APPEAR_PARAMS: SpringParams = { mass: 1, damping: 22, stiffness: 135, soft: true };
const CAMERA_X_PARAMS: SpringParams = { mass: 1, damping: 24, stiffness: 144, soft: true };

export class DesktopLineTransitionSpring {
  private readonly oldY = new AnalyticSpring(0, OLD_LINE_EXIT_PARAMS, 0.05, 0.25);
  private readonly oldAlpha = new AnalyticSpring(0, OLD_LINE_EXIT_PARAMS, 0.004, 0.02);
  private readonly oldScale = new AnalyticSpring(0.98, OLD_LINE_EXIT_PARAMS, 0.001, 0.01);
  private readonly newY = new AnalyticSpring(0, NEW_LINE_Y_PARAMS, 0.05, 0.25);
  private readonly newAlpha = new AnalyticSpring(1, NEW_LINE_APPEAR_PARAMS, 0.004, 0.02);
  private readonly newScale = new AnalyticSpring(1, NEW_LINE_APPEAR_PARAMS, 0.001, 0.01);

  start(enabled: boolean): void {
    if (!enabled) {
      this.snap();
      return;
    }
    this.oldY.setPosition(0);
    this.oldY.setTargetPosition(-12);
    this.oldAlpha.setPosition(1);
    this.oldAlpha.setTargetPosition(0);
    this.oldScale.setPosition(1);
    this.oldScale.setTargetPosition(0.98);

    this.newY.setPosition(12);
    this.newY.setTargetPosition(0);
    this.newAlpha.setPosition(0);
    this.newAlpha.setTargetPosition(1);
    this.newScale.setPosition(0.97);
    this.newScale.setTargetPosition(1);
  }

  snap(): void {
    this.oldY.setPosition(-12);
    this.oldAlpha.setPosition(0);
    this.oldScale.setPosition(0.98);
    this.newY.setPosition(0);
    this.newAlpha.setPosition(1);
    this.newScale.setPosition(1);
  }

  update(dtSec: number): boolean {
    const a = this.oldY.update(dtSec);
    const b = this.oldAlpha.update(dtSec);
    const c = this.oldScale.update(dtSec);
    const d = this.newY.update(dtSec);
    const e = this.newAlpha.update(dtSec);
    const f = this.newScale.update(dtSec);
    return a || b || c || d || e || f;
  }

  isActive(): boolean {
    return (
      !this.oldY.isSettled() ||
      !this.oldAlpha.isSettled() ||
      !this.oldScale.isSettled() ||
      !this.newY.isSettled() ||
      !this.newAlpha.isSettled() ||
      !this.newScale.isSettled()
    );
  }

  getState(): LineTransitionState {
    return {
      oldLine: {
        y: this.oldY.getCurrentPosition(),
        alpha: Math.max(0, Math.min(1, this.oldAlpha.getCurrentPosition())),
        scale: this.oldScale.getCurrentPosition(),
      },
      newLine: {
        y: this.newY.getCurrentPosition(),
        alpha: Math.max(0, Math.min(1, this.newAlpha.getCurrentPosition())),
        scale: this.newScale.getCurrentPosition(),
      },
    };
  }
}

export class DesktopCameraSpring {
  private readonly xSpring = new AnalyticSpring(0, CAMERA_X_PARAMS, 0.25, 0.5);

  snap(x: number): void {
    this.xSpring.setPosition(x);
  }

  setTarget(x: number): void {
    this.xSpring.setTargetPosition(x);
  }

  update(dtSec: number): boolean {
    return this.xSpring.update(dtSec);
  }

  getX(): number {
    return this.xSpring.getCurrentPosition();
  }

  isSettled(): boolean {
    return this.xSpring.isSettled();
  }
}

export function wordScale(progress: number, enabled: boolean): number {
  if (!enabled) return 1;
  const phase = Math.max(0, Math.min(1, progress));
  return 1 + 0.14 * Math.sin(Math.PI * phase);
}

export function easeOutCubic(t: number): number {
  const clamped = Math.max(0, Math.min(1, t));
  return 1 - Math.pow(1 - clamped, 3);
}

export function computeLineTransition(progress: number): LineTransitionState {
  const t = easeOutCubic(progress);

  return {
    oldLine: {
      y: -8 * t,
      alpha: Math.max(0, 1 - t),
      scale: 1 - 0.02 * t,
    },
    newLine: {
      y: 8 * (1 - t),
      alpha: Math.min(1, t),
      scale: 0.94 + 0.06 * t,
    },
  };
}

export function computeCameraTargetX(
  totalLineWidth: number,
  viewportWidth: number,
  currentWordCenterX: number,
): number {
  if (totalLineWidth <= viewportWidth) {
    return (viewportWidth - totalLineWidth) / 2;
  }

  const idealTx = viewportWidth / 2 - currentWordCenterX;
  const minTx = viewportWidth - totalLineWidth;
  const maxTx = 0;
  return Math.max(minTx, Math.min(maxTx, idealTx));
}

export function smoothCamera(
  current: number,
  target: number,
  deltaTimeMs: number,
  speed = 0.012,
): number {
  if (deltaTimeMs <= 0) return current;
  const factor = 1 - Math.exp(-speed * deltaTimeMs);
  return current + (target - current) * factor;
}
