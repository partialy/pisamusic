export const RADIO_LOGICAL_WIDTH = 596;
export const RADIO_LOGICAL_HEIGHT = 254;

export const FADER_SLOT = {
  x: 344,
  y: 174,
  w: 204,
  h: 10,
} as const;

export const FADER_TRAVEL_INSET = 12;
export const VOLUME_MIN = 0;
export const VOLUME_MAX = 100;

export function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

export function clampVolume(value: number): number {
  if (!Number.isFinite(value)) return VOLUME_MIN;
  return clamp(Math.round(value), VOLUME_MIN, VOLUME_MAX);
}

export function volumeFromLogicalX(logicalX: number): number {
  const travelLeft = FADER_SLOT.x + FADER_TRAVEL_INSET;
  const travelRight = FADER_SLOT.x + FADER_SLOT.w - FADER_TRAVEL_INSET;
  const ratio = clamp((logicalX - travelLeft) / (travelRight - travelLeft), 0, 1);
  return clampVolume(ratio * VOLUME_MAX);
}

export function handleXFromVolume(volume: number): number {
  const travelLeft = FADER_SLOT.x + FADER_TRAVEL_INSET;
  const travelRight = FADER_SLOT.x + FADER_SLOT.w - FADER_TRAVEL_INSET;
  const ratio = clampVolume(volume) / VOLUME_MAX;
  return travelLeft + ratio * (travelRight - travelLeft);
}

export function stepVolumeByWheel(currentVolume: number, deltaY: number): number {
  const current = clampVolume(currentVolume);
  if (!Number.isFinite(deltaY) || deltaY === 0) return current;
  return clampVolume(current + (deltaY < 0 ? 1 : -1));
}
