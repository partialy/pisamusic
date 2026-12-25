import { describe, expect, it } from "vitest";
import {
  clampVolume,
  FADER_SLOT,
  FADER_TRAVEL_INSET,
  handleXFromVolume,
  stepVolumeByWheel,
  VOLUME_MAX,
  VOLUME_MIN,
  volumeFromLogicalX,
} from "./fmRadioFaderMath";

describe("fmRadioFaderMath", () => {
  const travelLeft = FADER_SLOT.x + FADER_TRAVEL_INSET;
  const travelRight = FADER_SLOT.x + FADER_SLOT.w - FADER_TRAVEL_INSET;

  it("clamps volume strictly to [0, 100] integers", () => {
    expect(clampVolume(-15)).toBe(VOLUME_MIN);
    expect(clampVolume(0)).toBe(0);
    expect(clampVolume(50.4)).toBe(50);
    expect(clampVolume(50.6)).toBe(51);
    expect(clampVolume(120)).toBe(VOLUME_MAX);
    expect(clampVolume(Number.NaN)).toBe(0);
  });

  it("maps logical X positions across the fader travel span to 0..100", () => {
    expect(volumeFromLogicalX(travelLeft - 50)).toBe(0);
    expect(volumeFromLogicalX(travelLeft)).toBe(0);
    expect(volumeFromLogicalX((travelLeft + travelRight) / 2)).toBe(50);
    expect(volumeFromLogicalX(travelRight)).toBe(100);
    expect(volumeFromLogicalX(travelRight + 50)).toBe(100);
  });

  it("round-trips every integer step 0..100 with step precision 1", () => {
    for (let v = 0; v <= 100; v++) {
      const x = handleXFromVolume(v);
      expect(volumeFromLogicalX(x)).toBe(v);
    }
  });

  it("steps volume by +1 on wheel up and -1 on wheel down with bounds", () => {
    expect(stepVolumeByWheel(60, -100)).toBe(61);
    expect(stepVolumeByWheel(60, 100)).toBe(59);
    expect(stepVolumeByWheel(100, -120)).toBe(100);
    expect(stepVolumeByWheel(0, 120)).toBe(0);
    expect(stepVolumeByWheel(42, 0)).toBe(42);
  });
});
