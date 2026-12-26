import type { FmSource } from "@/types/fm";

export interface FmRadioPalette {
  shellTop: string;
  shellMid: string;
  shellBot: string;
  faceTop: string;
  faceBot: string;
  rimHi: string;
  rimLo: string;
  faceInsetShadow: string;
  shadow: string;
  auraRgba: string;
  accent: string;
  accentLight: string;
  accentSoft: string;
  ringStart: string;
  ringTrack: string;
  shimmerMid: string;
  shimmerBright: string;
  knobGlow: string;
  btnShadow: string;
  metalA: string;
  metalB: string;
  metalC: string;
  cdTintA: string;
  cdTintB: string;
  cdTintC: string;
  wellBg: string;
  holeBg: string;
  text: string;
  sub: string;
  keyBg: string;
  keyFg: string;
  glassBg: string;
}

const LIGHT_PALETTES: Record<FmSource, FmRadioPalette> = {
  K: {
    shellTop: "#ffffff",
    shellMid: "#f2f8ff",
    shellBot: "#dfeeff",
    faceTop: "#ffffff",
    faceBot: "#f6faff",
    rimHi: "rgba(255,255,255,0.98)",
    rimLo: "rgba(43, 140, 255, 0.20)",
    faceInsetShadow: "rgba(30, 90, 168, 0.12)",
    shadow: "rgba(43, 140, 255, 0.13)",
    auraRgba: "rgba(124, 196, 255, 0.22)",
    accent: "#2b8cff",
    accentLight: "#7cc4ff",
    accentSoft: "rgba(43, 140, 255, 0.11)",
    ringStart: "#d6ecff",
    ringTrack: "rgba(43, 140, 255, 0.14)",
    shimmerMid: "rgba(43, 140, 255, 0.72)",
    shimmerBright: "rgba(124, 196, 255, 0.94)",
    knobGlow: "rgba(43, 140, 255, 0.40)",
    btnShadow: "rgba(43, 140, 255, 0.30)",
    metalA: "#ffffff",
    metalB: "#cfd8e4",
    metalC: "#7b889c",
    cdTintA: "#d9ecff",
    cdTintB: "#ffffff",
    cdTintC: "#c2e0ff",
    wellBg: "rgba(20, 90, 175, 0.062)",
    holeBg: "rgba(24, 72, 130, 0.16)",
    text: "#141b26",
    sub: "#5d6e82",
    keyBg: "#eaf3ff",
    keyFg: "#3b5775",
    glassBg: "#121a28",
  },
  Q: {
    shellTop: "#ffffff",
    shellMid: "#f0fbf6",
    shellBot: "#dcf5ea",
    faceTop: "#ffffff",
    faceBot: "#f5fcf9",
    rimHi: "rgba(255,255,255,0.98)",
    rimLo: "rgba(52, 190, 137, 0.20)",
    faceInsetShadow: "rgba(22, 118, 84, 0.12)",
    shadow: "rgba(52, 190, 137, 0.13)",
    auraRgba: "rgba(128, 226, 187, 0.22)",
    accent: "#34be89",
    accentLight: "#80e2bb",
    accentSoft: "rgba(52, 190, 137, 0.12)",
    ringStart: "#d8f8ea",
    ringTrack: "rgba(52, 190, 137, 0.15)",
    shimmerMid: "rgba(52, 190, 137, 0.72)",
    shimmerBright: "rgba(128, 226, 187, 0.94)",
    knobGlow: "rgba(52, 190, 137, 0.40)",
    btnShadow: "rgba(52, 190, 137, 0.30)",
    metalA: "#ffffff",
    metalB: "#cddad5",
    metalC: "#788e86",
    cdTintA: "#d5f5e8",
    cdTintB: "#ffffff",
    cdTintC: "#bcecd8",
    wellBg: "rgba(20, 125, 88, 0.062)",
    holeBg: "rgba(22, 102, 74, 0.16)",
    text: "#13231d",
    sub: "#557065",
    keyBg: "#e6f7f0",
    keyFg: "#2f5c4b",
    glassBg: "#10201a",
  },
  Y: {
    shellTop: "#ffffff",
    shellMid: "#fff4f6",
    shellBot: "#fce2e6",
    faceTop: "#ffffff",
    faceBot: "#fff8f9",
    rimHi: "rgba(255,255,255,0.98)",
    rimLo: "rgba(239, 107, 126, 0.20)",
    faceInsetShadow: "rgba(166, 56, 76, 0.12)",
    shadow: "rgba(239, 107, 126, 0.13)",
    auraRgba: "rgba(251, 168, 181, 0.22)",
    accent: "#ef6b7e",
    accentLight: "#fba8b5",
    accentSoft: "rgba(239, 107, 126, 0.11)",
    ringStart: "#ffe0e5",
    ringTrack: "rgba(239, 107, 126, 0.15)",
    shimmerMid: "rgba(239, 107, 126, 0.72)",
    shimmerBright: "rgba(251, 168, 181, 0.94)",
    knobGlow: "rgba(239, 107, 126, 0.40)",
    btnShadow: "rgba(239, 107, 126, 0.30)",
    metalA: "#ffffff",
    metalB: "#dbd3d7",
    metalC: "#8c7e84",
    cdTintA: "#fde0e5",
    cdTintB: "#ffffff",
    cdTintC: "#f9ccd4",
    wellBg: "rgba(175, 58, 78, 0.062)",
    holeBg: "rgba(130, 48, 66, 0.16)",
    text: "#22171a",
    sub: "#7a6369",
    keyBg: "#fcedef",
    keyFg: "#6b424c",
    glassBg: "#1c1518",
  },
};

const DARK_PALETTES: Record<FmSource, FmRadioPalette> = {
  K: {
    shellTop: "#1f2b3f",
    shellMid: "#172030",
    shellBot: "#111723",
    faceTop: "#1a2333",
    faceBot: "#131926",
    rimHi: "rgba(150, 204, 255, 0.26)",
    rimLo: "rgba(0, 0, 0, 0.72)",
    faceInsetShadow: "rgba(0, 0, 0, 0.64)",
    shadow: "rgba(0, 0, 0, 0.56)",
    auraRgba: "rgba(77, 163, 255, 0.14)",
    accent: "#4da3ff",
    accentLight: "#96ccff",
    accentSoft: "rgba(77, 163, 255, 0.18)",
    ringStart: "#d6ecff",
    ringTrack: "rgba(150, 204, 255, 0.15)",
    shimmerMid: "rgba(77, 163, 255, 0.75)",
    shimmerBright: "rgba(150, 204, 255, 0.95)",
    knobGlow: "rgba(77, 163, 255, 0.44)",
    btnShadow: "rgba(43, 140, 255, 0.36)",
    metalA: "#dce7f5",
    metalB: "#6d7e96",
    metalC: "#232c3b",
    cdTintA: "#283e5c",
    cdTintB: "#a4ccf5",
    cdTintC: "#1b2b40",
    wellBg: "rgba(255, 255, 255, 0.065)",
    holeBg: "rgba(0, 0, 0, 0.45)",
    text: "#f5f8fc",
    sub: "#8ea2ba",
    keyBg: "rgba(255, 255, 255, 0.08)",
    keyFg: "#d6e7fa",
    glassBg: "#0b101a",
  },
  Q: {
    shellTop: "#1a2e29",
    shellMid: "#142320",
    shellBot: "#0f1a18",
    faceTop: "#162622",
    faceBot: "#111d1b",
    rimHi: "rgba(150, 235, 208, 0.25)",
    rimLo: "rgba(0, 0, 0, 0.72)",
    faceInsetShadow: "rgba(0, 0, 0, 0.64)",
    shadow: "rgba(0, 0, 0, 0.56)",
    auraRgba: "rgba(76, 212, 160, 0.14)",
    accent: "#4cd4a0",
    accentLight: "#96ebd0",
    accentSoft: "rgba(76, 212, 160, 0.18)",
    ringStart: "#d8f8ea",
    ringTrack: "rgba(150, 235, 208, 0.15)",
    shimmerMid: "rgba(76, 212, 160, 0.75)",
    shimmerBright: "rgba(150, 235, 208, 0.95)",
    knobGlow: "rgba(76, 212, 160, 0.44)",
    btnShadow: "rgba(52, 190, 137, 0.36)",
    metalA: "#d4ece4",
    metalB: "#658078",
    metalC: "#1f2e2a",
    cdTintA: "#22453b",
    cdTintB: "#9ee0ca",
    cdTintC: "#162e27",
    wellBg: "rgba(255, 255, 255, 0.065)",
    holeBg: "rgba(0, 0, 0, 0.45)",
    text: "#f4fbf8",
    sub: "#89a89d",
    keyBg: "rgba(255, 255, 255, 0.08)",
    keyFg: "#d3f2e6",
    glassBg: "#091311",
  },
  Y: {
    shellTop: "#322026",
    shellMid: "#24181d",
    shellBot: "#191115",
    faceTop: "#261a1f",
    faceBot: "#1c1317",
    rimHi: "rgba(253, 179, 190, 0.25)",
    rimLo: "rgba(0, 0, 0, 0.72)",
    faceInsetShadow: "rgba(0, 0, 0, 0.64)",
    shadow: "rgba(0, 0, 0, 0.56)",
    auraRgba: "rgba(244, 122, 140, 0.14)",
    accent: "#f47a8c",
    accentLight: "#fdb3be",
    accentSoft: "rgba(244, 122, 140, 0.18)",
    ringStart: "#ffe0e5",
    ringTrack: "rgba(253, 179, 190, 0.15)",
    shimmerMid: "rgba(244, 122, 140, 0.75)",
    shimmerBright: "rgba(253, 179, 190, 0.95)",
    knobGlow: "rgba(244, 122, 140, 0.44)",
    btnShadow: "rgba(239, 107, 126, 0.36)",
    metalA: "#ebd9dd",
    metalB: "#7d6b71",
    metalC: "#2b2226",
    cdTintA: "#4d2f38",
    cdTintB: "#e8b3be",
    cdTintC: "#301d23",
    wellBg: "rgba(255, 255, 255, 0.065)",
    holeBg: "rgba(0, 0, 0, 0.45)",
    text: "#fcf5f7",
    sub: "#a68f96",
    keyBg: "rgba(255, 255, 255, 0.08)",
    keyFg: "#f0d7dc",
    glassBg: "#120c0e",
  },
};

export function getRadioPalette(source: FmSource, dark: boolean): FmRadioPalette {
  return dark ? DARK_PALETTES[source] : LIGHT_PALETTES[source];
}
