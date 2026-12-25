import type { FmSource, WyFmMoodKey } from "@/types/fm";
import {
  clamp,
  FADER_SLOT,
  handleXFromVolume,
  RADIO_LOGICAL_HEIGHT,
  RADIO_LOGICAL_WIDTH,
  VOLUME_MAX,
} from "./fmRadioFaderMath";
import { getRadioPalette, type FmRadioPalette } from "./fmRadioPalette";

export interface RadioHitRegion {
  id: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface RadioRenderState {
  source: FmSource;
  dark: boolean;
  isPlaying: boolean;
  isBuffering: boolean;
  isFetching: boolean;
  songProgress: number;
  shimmerHeadDeg: number;
  discAngle: number;
  needleFreq: number;
  volume: number;
  volumeHighlightSec: number;
  faderActive: boolean;
  pressKey: string | null;
  trackTitle: string;
  trackSubtitle: string;
  coverImage: HTMLImageElement | null;
  yMode: WyFmMoodKey;
  yHasScene: boolean;
  kDropdownLabel: string;
  qDropdownLabel: string;
  nowMs: number;
}

const Y_MODE_LABELS: { id: WyFmMoodKey; name: string }[] = [
  { id: "DEFAULT", name: "默认" },
  { id: "FAMILIAR", name: "熟悉" },
  { id: "EXPLORE", name: "探索" },
  { id: "aidj", name: "AI" },
];

let cachedNoiseTile: HTMLCanvasElement | null = null;

function getNoiseTile(): HTMLCanvasElement | null {
  if (typeof document === "undefined") return null;
  if (cachedNoiseTile) return cachedNoiseTile;
  const s = 96;
  const c = document.createElement("canvas");
  c.width = s;
  c.height = s;
  const g = c.getContext("2d");
  if (!g) return null;
  const img = g.createImageData(s, s);
  let seed = 42197;
  for (let i = 0; i < s * s; i++) {
    seed = (seed * 1664525 + 1013904223) >>> 0;
    const v = (seed >>> 24) & 255;
    const k = i * 4;
    img.data[k] = v;
    img.data[k + 1] = v;
    img.data[k + 2] = v;
    img.data[k + 3] = v > 230 ? 22 : v < 25 ? 18 : 8;
  }
  g.putImageData(img, 0, 0);
  cachedNoiseTile = c;
  return c;
}

function roundRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
): void {
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + w, y, x + w, y + h, r);
  ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r);
  ctx.arcTo(x, y, x + w, y, r);
  ctx.closePath();
}

function fitText(g: CanvasRenderingContext2D, text: string, maxW: number): string {
  if (g.measureText(text).width <= maxW) return text;
  let t = text;
  while (t.length > 1 && g.measureText(`${t}…`).width > maxW) {
    t = t.slice(0, -1);
  }
  return `${t}…`;
}

function createSourceLinear(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  x0: number,
  y0: number,
  x1: number,
  y1: number,
): CanvasGradient {
  const grad = g.createLinearGradient(x0, y0, x1, y1);
  grad.addColorStop(0, pal.accentLight);
  grad.addColorStop(1, pal.accent);
  return grad;
}

function createSourceRingGrad(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  cx: number,
  cy: number,
  startAngle = -Math.PI / 2,
): CanvasGradient {
  const grad = g.createConicGradient(startAngle, cx, cy);
  grad.addColorStop(0.0, pal.ringStart);
  grad.addColorStop(0.45, pal.accentLight);
  grad.addColorStop(1.0, pal.accent);
  return grad;
}

function drawDesktopCabinet(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  st: RadioRenderState,
): void {
  const bx = 10;
  const by = 20;
  const bw = RADIO_LOGICAL_WIDTH - 20;
  const bh = 218;
  const br = 22;

  // 1. Rubber feet
  g.save();
  g.fillStyle = st.dark ? "#07090e" : "#334155";
  roundRect(g, bx + 38, by + bh - 3, 40, 8, 4);
  g.fill();
  roundRect(g, bx + bw - 78, by + bh - 3, 40, 8, 4);
  g.fill();
  g.restore();

  // 2. Two-stage chrome antenna
  g.save();
  const baseGrad = g.createLinearGradient(bx + 36, by - 5, bx + 54, by - 5);
  baseGrad.addColorStop(0, pal.metalC);
  baseGrad.addColorStop(0.45, pal.metalA);
  baseGrad.addColorStop(1, pal.metalC);
  g.fillStyle = baseGrad;
  roundRect(g, bx + 36, by - 5, 18, 8, 3);
  g.fill();

  const ax0 = bx + 45;
  const ay0 = by - 3;
  const ax1 = bx + 148;
  const ay1 = 7;
  const ax2 = bx + 220;
  const ay2 = 4.8;
  g.lineCap = "round";
  g.strokeStyle = pal.metalC;
  g.lineWidth = 3.8;
  g.beginPath();
  g.moveTo(ax0, ay0);
  g.lineTo(ax1, ay1);
  g.stroke();
  g.strokeStyle = pal.metalA;
  g.lineWidth = 1.4;
  g.beginPath();
  g.moveTo(ax0, ay0 - 0.6);
  g.lineTo(ax1, ay1 - 0.6);
  g.stroke();
  g.strokeStyle = pal.metalC;
  g.lineWidth = 2.4;
  g.beginPath();
  g.moveTo(ax1, ay1);
  g.lineTo(ax2, ay2);
  g.stroke();
  g.strokeStyle = pal.metalA;
  g.lineWidth = 0.9;
  g.beginPath();
  g.moveTo(ax1, ay1 - 0.4);
  g.lineTo(ax2, ay2 - 0.4);
  g.stroke();

  const tipG = g.createRadialGradient(ax2 - 1, ay2 - 1, 0.5, ax2, ay2, 3.4);
  tipG.addColorStop(0, "#ffffff");
  tipG.addColorStop(0.55, pal.metalB);
  tipG.addColorStop(1, pal.metalC);
  g.fillStyle = tipG;
  g.beginPath();
  g.arc(ax2, ay2, 3.2, 0, Math.PI * 2);
  g.fill();
  g.restore();

  // 3. Top-right physical hardware keys
  g.save();
  const topKeyGrad = g.createLinearGradient(0, by - 6, 0, by + 1);
  topKeyGrad.addColorStop(0, pal.metalA);
  topKeyGrad.addColorStop(1, pal.metalC);
  g.fillStyle = topKeyGrad;
  roundRect(g, bx + bw - 102, by - 5, 28, 7, 3);
  g.fill();
  roundRect(g, bx + bw - 66, by - 5, 22, 7, 3);
  g.fill();
  g.restore();

  // 4. Main thick sandblasted cabinet
  g.save();
  g.shadowColor = pal.shadow;
  g.shadowBlur = 22;
  g.shadowOffsetY = 9;
  roundRect(g, bx, by, bw, bh, br);
  const shellGrad = g.createLinearGradient(bx, by, bx + bw, by + bh);
  shellGrad.addColorStop(0, pal.shellTop);
  shellGrad.addColorStop(0.58, pal.shellMid);
  shellGrad.addColorStop(1, pal.shellBot);
  g.fillStyle = shellGrad;
  g.fill();
  g.restore();

  // Ambient single-hue diffuse + fine grain
  g.save();
  roundRect(g, bx, by, bw, bh, br);
  g.clip();
  const aura = g.createRadialGradient(
    bx + bw - 90,
    by + bh - 36,
    10,
    bx + bw - 90,
    by + bh - 36,
    220,
  );
  aura.addColorStop(0, pal.auraRgba);
  aura.addColorStop(1, "rgba(255,255,255,0)");
  g.fillStyle = aura;
  g.fillRect(bx, by, bw, bh);
  const noise = getNoiseTile();
  if (noise) {
    const pattern = g.createPattern(noise, "repeat");
    if (pattern) {
      g.globalAlpha = st.dark ? 0.5 : 0.28;
      g.fillStyle = pattern;
      g.fillRect(bx, by, bw, bh);
    }
  }
  g.restore();

  // CNC chamfer rim
  const rimGrad = g.createLinearGradient(bx, by, bx + bw, by + bh);
  rimGrad.addColorStop(0, pal.rimHi);
  rimGrad.addColorStop(
    0.55,
    st.dark ? "rgba(255,255,255,0.06)" : "rgba(255,255,255,0.72)",
  );
  rimGrad.addColorStop(1, pal.rimLo);
  roundRect(g, bx + 0.7, by + 0.7, bw - 1.4, bh - 1.4, br);
  g.strokeStyle = rimGrad;
  g.lineWidth = 1.3;
  g.stroke();

  // 5. Recessed front faceplate
  const fx = bx + 8;
  const fy = by + 8;
  const fw = bw - 16;
  const fh = bh - 20;
  const fr = 16;
  g.save();
  roundRect(g, fx, fy, fw, fh, fr);
  const faceGrad = g.createLinearGradient(fx, fy, fx, fy + fh);
  faceGrad.addColorStop(0, pal.faceTop);
  faceGrad.addColorStop(1, pal.faceBot);
  g.fillStyle = faceGrad;
  g.fill();
  g.strokeStyle = pal.faceInsetShadow;
  g.lineWidth = 1.1;
  g.stroke();
  g.restore();

  // 6. Bottom 8 micro speaker holes + nameplate
  g.save();
  g.fillStyle = pal.faceInsetShadow;
  for (let i = 0; i < 8; i++) {
    g.beginPath();
    g.arc(bx + 32 + i * 7.5, by + bh - 5.5, 1.3, 0, Math.PI * 2);
    g.fill();
  }
  g.fillStyle = st.volumeHighlightSec > 0 ? pal.accent : pal.sub;
  g.font = "800 8.5px ui-monospace, Consolas, monospace";
  g.textAlign = "right";
  g.fillText(`VOL ${st.volume}/${VOLUME_MAX}  ·  FM ${st.source}`, bx + bw - 22, by + bh - 2.6);
  g.textAlign = "left";
  g.restore();
}

function drawFallbackCover(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  coverR: number,
): void {
  const grad = g.createLinearGradient(-coverR, -coverR, coverR, coverR);
  grad.addColorStop(0, pal.accentLight);
  grad.addColorStop(0.55, pal.accent);
  grad.addColorStop(1, pal.glassBg);
  g.fillStyle = grad;
  g.fillRect(-coverR, -coverR, coverR * 2, coverR * 2);

  g.strokeStyle = "rgba(255,255,255,0.24)";
  g.lineWidth = 1.6;
  g.beginPath();
  g.arc(0, 0, coverR * 0.55, 0, Math.PI * 2);
  g.stroke();
}

function drawCdStage(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  st: RadioRenderState,
  cx: number,
  cy: number,
): void {
  const outerR = 54;
  const coverR = 40;
  const ringR = 60.5;

  g.save();
  // Base track
  g.strokeStyle = pal.ringTrack;
  g.lineWidth = 3.6;
  g.beginPath();
  g.arc(cx, cy, ringR, 0, Math.PI * 2);
  g.stroke();

  // Real playback progress arc
  const frac = clamp(st.songProgress, 0, 1);
  const startAng = -Math.PI / 2;
  const endAng = startAng + Math.PI * 2 * frac;
  const buffering = st.isBuffering || st.isFetching;

  if (frac > 0.004) {
    g.save();
    g.strokeStyle = createSourceRingGrad(g, pal, cx, cy, startAng);
    g.lineWidth = 3.8;
    g.lineCap = "round";
    g.globalAlpha = buffering ? 0.42 : 1.0;
    g.shadowColor = pal.btnShadow;
    g.shadowBlur = 7;
    g.beginPath();
    g.arc(cx, cy, ringR, startAng, endAng);
    g.stroke();
    g.restore();

    if (!buffering) {
      const hx = cx + Math.cos(endAng) * ringR;
      const hy = cy + Math.sin(endAng) * ringR;
      g.save();
      g.shadowColor = "#ffffff";
      g.shadowBlur = 5;
      g.fillStyle = "#ffffff";
      g.beginPath();
      g.arc(hx, hy, 2.5, 0, Math.PI * 2);
      g.fill();
      g.restore();
    }
  }

  // 195-deg single-hue comet shimmer while buffering or fetching
  if (buffering) {
    const arcSpan = (195 * Math.PI) / 180;
    const head = (st.shimmerHeadDeg * Math.PI) / 180;
    const tail = head - arcSpan;
    g.save();
    const sh = g.createConicGradient(tail, cx, cy);
    sh.addColorStop(0.0, "rgba(255,255,255,0)");
    sh.addColorStop(0.22, pal.shimmerMid);
    sh.addColorStop(0.4, pal.shimmerBright);
    sh.addColorStop(0.5, "#ffffff");
    sh.addColorStop(0.54, "rgba(255,255,255,0)");
    sh.addColorStop(1.0, "rgba(255,255,255,0)");
    g.strokeStyle = sh;
    g.lineWidth = 4.2;
    g.lineCap = "round";
    g.beginPath();
    g.arc(cx, cy, ringR, tail, head);
    g.stroke();
    g.restore();
  }

  // CD metallic platter
  g.save();
  g.shadowColor = st.dark ? "rgba(0,0,0,0.62)" : "rgba(15,23,42,0.15)";
  g.shadowBlur = 12;
  g.shadowOffsetY = 5;
  const cdGrad = g.createConicGradient(0.45, cx, cy);
  cdGrad.addColorStop(0.0, pal.cdTintA);
  cdGrad.addColorStop(0.18, pal.cdTintB);
  cdGrad.addColorStop(0.36, pal.cdTintC);
  cdGrad.addColorStop(0.54, pal.cdTintA);
  cdGrad.addColorStop(0.72, pal.cdTintB);
  cdGrad.addColorStop(0.88, pal.cdTintC);
  cdGrad.addColorStop(1.0, pal.cdTintA);
  g.fillStyle = cdGrad;
  g.beginPath();
  g.arc(cx, cy, outerR, 0, Math.PI * 2);
  g.fill();
  g.restore();

  for (let i = 0; i < 9; i++) {
    const gr = coverR + 2.6 + i * 1.65;
    g.strokeStyle =
      i % 2 === 0
        ? st.dark
          ? "rgba(255,255,255,0.14)"
          : "rgba(255,255,255,0.58)"
        : "rgba(15,23,42,0.08)";
    g.lineWidth = 0.7;
    g.beginPath();
    g.arc(cx, cy, gr, 0, Math.PI * 2);
    g.stroke();
  }

  // Rotating circular album art
  g.save();
  g.translate(cx, cy);
  g.rotate(st.discAngle);
  g.beginPath();
  g.arc(0, 0, coverR, 0, Math.PI * 2);
  g.clip();
  if (st.coverImage && st.coverImage.complete && st.coverImage.naturalWidth > 0) {
    g.drawImage(st.coverImage, -coverR, -coverR, coverR * 2, coverR * 2);
  } else {
    drawFallbackCover(g, pal, coverR);
  }
  g.restore();

  g.strokeStyle = "rgba(255,255,255,0.75)";
  g.lineWidth = 1.4;
  g.beginPath();
  g.arc(cx, cy, coverR, 0, Math.PI * 2);
  g.stroke();
  g.fillStyle = "rgba(0,0,0,0.36)";
  g.beginPath();
  g.arc(cx, cy, 10.5, 0, Math.PI * 2);
  g.fill();
  g.strokeStyle = "rgba(255,255,255,0.45)";
  g.lineWidth = 0.9;
  g.stroke();
  g.fillStyle = st.dark ? "#141820" : "#f4f7fb";
  g.beginPath();
  g.arc(cx, cy, 4.4, 0, Math.PI * 2);
  g.fill();
  g.restore();
}

function drawCircleControl(
  g: CanvasRenderingContext2D,
  hitRegions: RadioHitRegion[],
  pressKey: string | null,
  id: string,
  cx: number,
  cy: number,
  r: number,
  bgStyle: string | CanvasGradient,
  fg: string,
  drawIcon: (ctx: CanvasRenderingContext2D, x: number, y: number) => void,
  isPrimary = false,
  shadowColor = "",
): void {
  hitRegions.push({ id, x: cx - r, y: cy - r, w: r * 2, h: r * 2 });
  const pressed = pressKey === id;
  g.save();
  if (pressed) {
    g.translate(cx, cy);
    g.scale(0.92, 0.92);
    g.translate(-cx, -cy);
  }
  if (isPrimary) {
    g.shadowColor = shadowColor;
    g.shadowBlur = 14;
    g.shadowOffsetY = 4;
  }
  g.fillStyle = bgStyle;
  g.beginPath();
  g.arc(cx, cy, r, 0, Math.PI * 2);
  g.fill();
  g.shadowBlur = 0;
  g.shadowOffsetY = 0;

  const dome = g.createLinearGradient(cx, cy - r, cx, cy + r);
  dome.addColorStop(0, isPrimary ? "rgba(255,255,255,0.34)" : "rgba(255,255,255,0.48)");
  dome.addColorStop(0.5, "rgba(255,255,255,0)");
  dome.addColorStop(1, "rgba(0,0,0,0.09)");
  g.fillStyle = dome;
  g.beginPath();
  g.arc(cx, cy, r, 0, Math.PI * 2);
  g.fill();

  g.fillStyle = fg;
  g.strokeStyle = fg;
  drawIcon(g, cx, cy);
  g.restore();
}

function drawPlayPauseGlyph(
  g: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  playing: boolean,
): void {
  if (playing) {
    roundRect(g, cx - 6, cy - 7.5, 4.2, 15, 1.6);
    g.fill();
    roundRect(g, cx + 1.8, cy - 7.5, 4.2, 15, 1.6);
    g.fill();
  } else {
    g.beginPath();
    g.moveTo(cx - 4.5, cy - 7.8);
    g.lineTo(cx + 8, cy);
    g.lineTo(cx - 4.5, cy + 7.8);
    g.closePath();
    g.fill();
  }
}

function drawNextGlyph(g: CanvasRenderingContext2D, cx: number, cy: number): void {
  g.beginPath();
  g.moveTo(cx - 6, cy - 5.6);
  g.lineTo(cx + 2.4, cy);
  g.lineTo(cx - 6, cy + 5.6);
  g.closePath();
  g.fill();
  roundRect(g, cx + 3.5, cy - 5.6, 2.5, 11.2, 1);
  g.fill();
}

function drawPrevGlyph(g: CanvasRenderingContext2D, cx: number, cy: number): void {
  roundRect(g, cx - 6, cy - 5.6, 2.5, 11.2, 1);
  g.fill();
  g.beginPath();
  g.moveTo(cx + 6, cy - 5.6);
  g.lineTo(cx - 2.4, cy);
  g.lineTo(cx + 6, cy + 5.6);
  g.closePath();
  g.fill();
}

function drawBrokenHeartGlyph(
  g: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  dark: boolean,
): void {
  g.save();
  g.translate(cx, cy);
  g.beginPath();
  g.moveTo(0, 6.8);
  g.bezierCurveTo(-9.5, 0.5, -9, -7, -3.8, -7);
  g.bezierCurveTo(-1.3, -7, 0, -4.8, 0, -4.8);
  g.bezierCurveTo(0, -4.8, 1.3, -7, 3.8, -7);
  g.bezierCurveTo(9, -7, 9.5, 0.5, 0, 6.8);
  g.fill();
  g.strokeStyle = dark ? "#1c1820" : "#ffffff";
  g.lineWidth = 1.5;
  g.lineCap = "round";
  g.lineJoin = "round";
  g.beginPath();
  g.moveTo(0.4, -4.8);
  g.lineTo(-1.3, -0.5);
  g.lineTo(1.3, 1.1);
  g.lineTo(-0.5, 5.2);
  g.stroke();
  g.restore();
}

function drawRefreshGlyph(g: CanvasRenderingContext2D, cx: number, cy: number): void {
  g.lineWidth = 2;
  g.lineCap = "round";
  g.beginPath();
  g.arc(cx, cy, 6, 0.35, Math.PI * 1.72);
  g.stroke();
  g.beginPath();
  g.moveTo(cx + 3, cy - 7.4);
  g.lineTo(cx + 6, cy - 4);
  g.lineTo(cx + 2, cy - 3);
  g.stroke();
}

function drawDjVolumeFader(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  st: RadioRenderState,
  hitRegions: RadioHitRegion[],
): void {
  const { x, y, w, h } = FADER_SLOT;
  const hitPadY = 20;
  hitRegions.push({
    id: "volume_fader",
    x: x - 14,
    y: y - hitPadY,
    w: w + 28,
    h: h + hitPadY * 2,
  });

  g.save();
  g.fillStyle = pal.sub;
  g.font = "800 9.5px ui-monospace, Consolas, monospace";
  g.fillText("VOL", x, y - 13);

  g.fillStyle = st.volumeHighlightSec > 0 || st.faderActive ? pal.accent : pal.text;
  g.font = "800 12.5px ui-monospace, Consolas, monospace";
  g.textAlign = "right";
  g.fillText(`${st.volume}`, x + w, y - 12);
  g.textAlign = "left";

  // Recessed fader rail
  roundRect(g, x, y, w, h, 5);
  g.fillStyle = st.dark ? "#0a0d14" : "#dce4f0";
  g.fill();
  g.strokeStyle = pal.faceInsetShadow;
  g.lineWidth = 1;
  g.stroke();

  // Center mechanical slot
  roundRect(g, x + 4, y + 3.5, w - 8, 3, 1.5);
  g.fillStyle = st.dark ? "#04060a" : "rgba(15, 23, 42, 0.22)";
  g.fill();

  const ratio = clamp(st.volume / VOLUME_MAX, 0, 1);
  const travelLeft = x + 12;
  const travelRight = x + w - 12;
  const handleX = handleXFromVolume(st.volume);

  if (ratio > 0.002) {
    roundRect(g, x + 2, y + 2, Math.max(6, handleX - x - 2), h - 4, 3);
    g.fillStyle = createSourceLinear(g, pal, x, y, x + w, y);
    g.fill();
  }

  // Precision ticks
  for (let i = 0; i <= 20; i++) {
    const tx = travelLeft + (i / 20) * (travelRight - travelLeft);
    const major = i % 5 === 0;
    g.strokeStyle = major ? pal.sub : pal.faceInsetShadow;
    g.lineWidth = major ? 1.1 : 0.75;
    g.beginPath();
    g.moveTo(tx, y + h + 4);
    g.lineTo(tx, y + h + (major ? 9.5 : 7));
    g.stroke();
  }
  g.fillStyle = pal.sub;
  g.font = "700 8.5px ui-monospace, Consolas, monospace";
  g.fillText("0", travelLeft - 2, y + h + 19);
  g.textAlign = "center";
  g.fillText("50", (travelLeft + travelRight) / 2, y + h + 19);
  g.textAlign = "right";
  g.fillText("100", travelRight + 4, y + h + 19);
  g.textAlign = "left";

  // 3D metallic DJ Crossfader cap
  const capW = 24;
  const capH = 26;
  const capX = handleX - capW / 2;
  const capY = y + h / 2 - capH / 2;

  g.save();
  g.shadowColor = st.faderActive
    ? pal.knobGlow
    : st.dark
      ? "rgba(0,0,0,0.65)"
      : "rgba(15,23,42,0.22)";
  g.shadowBlur = st.faderActive ? 12 : 7;
  g.shadowOffsetY = 3;
  const capGrad = g.createLinearGradient(capX, capY, capX + capW, capY);
  capGrad.addColorStop(0.0, pal.metalC);
  capGrad.addColorStop(0.22, pal.metalA);
  capGrad.addColorStop(0.5, pal.metalB);
  capGrad.addColorStop(0.78, pal.metalA);
  capGrad.addColorStop(1.0, pal.metalC);
  roundRect(g, capX, capY, capW, capH, 6);
  g.fillStyle = capGrad;
  g.fill();
  g.restore();

  roundRect(g, capX + 0.5, capY + 0.5, capW - 1, capH - 1, 5.5);
  g.strokeStyle = st.faderActive ? pal.accent : pal.rimHi;
  g.lineWidth = st.faderActive ? 1.4 : 0.9;
  g.stroke();

  g.strokeStyle = "rgba(0,0,0,0.24)";
  g.lineWidth = 1;
  for (const dx of [-5.5, 5.5]) {
    g.beginPath();
    g.moveTo(handleX + dx, capY + 5);
    g.lineTo(handleX + dx, capY + capH - 5);
    g.stroke();
  }

  roundRect(g, handleX - 1.3, capY + 4, 2.6, capH - 8, 1.3);
  g.fillStyle = pal.accent;
  g.fill();
  g.restore();
}

function drawCenterStage(
  g: CanvasRenderingContext2D,
  pal: FmRadioPalette,
  st: RadioRenderState,
  hitRegions: RadioHitRegion[],
): void {
  const cx0 = 176;
  const cyTop = 40;

  if (st.source === "Y") {
    g.fillStyle = pal.text;
    g.font = '800 13.5px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText("私人 FM", cx0, cyTop + 17);
    g.fillStyle = pal.sub;
    g.font = "700 10.5px ui-monospace, Consolas, monospace";
    g.fillText(`${st.needleFreq.toFixed(1)} MHz`, cx0 + 58, cyTop + 17);

    const mX = 342;
    const mW = 216;
    const mH = 26;
    roundRect(g, mX, cyTop, mW, mH, 13);
    g.fillStyle = pal.wellBg;
    g.fill();
    const segW = (mW - 6) / 4;
    Y_MODE_LABELS.forEach((m, idx) => {
      const bx = mX + 3 + idx * segW;
      hitRegions.push({ id: `y_mode_${m.id}`, x: bx, y: cyTop, w: segW, h: mH });
      const active = !st.yHasScene && st.yMode === m.id;
      if (active) {
        roundRect(g, bx, cyTop + 3, segW, mH - 6, 10);
        g.fillStyle = createSourceLinear(g, pal, bx, cyTop, bx + segW, cyTop + mH);
        g.fill();
      }
      g.fillStyle = active ? "#ffffff" : pal.sub;
      g.font = '700 11px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
      g.textAlign = "center";
      g.fillText(m.name, bx + segW / 2, cyTop + 16.5);
    });
    g.textAlign = "left";
  } else if (st.source === "K") {
    const gX = cx0;
    const gW = 248;
    const gH = 26;
    roundRect(g, gX, cyTop, gW, gH, 13);
    g.fillStyle = pal.glassBg;
    g.fill();
    for (let i = 0; i <= 28; i++) {
      const tx = gX + 12 + (i / 28) * (gW - 24);
      const major = i % 7 === 0;
      g.strokeStyle = major ? "rgba(255,255,255,0.48)" : "rgba(255,255,255,0.16)";
      g.lineWidth = major ? 1.1 : 0.7;
      g.beginPath();
      g.moveTo(tx, cyTop + 6);
      g.lineTo(tx, cyTop + (major ? 18 : 13));
      g.stroke();
    }
    const nf = clamp((st.needleFreq - 87.5) / 21.0, 0, 1);
    const nx = gX + 12 + nf * (gW - 24);
    g.save();
    g.strokeStyle = pal.accentLight;
    g.shadowColor = pal.accent;
    g.shadowBlur = 7;
    g.lineWidth = 2.4;
    g.beginPath();
    g.moveTo(nx, cyTop + 3);
    g.lineTo(nx, cyTop + 23);
    g.stroke();
    g.restore();

    const pX = 432;
    const pW = 126;
    const pH = 26;
    roundRect(g, pX, cyTop, pW, pH, 13);
    g.fillStyle = pal.accentSoft;
    g.fill();
    g.fillStyle = pal.accent;
    g.beginPath();
    g.arc(pX + 11, cyTop + 13, 3.2, 0, Math.PI * 2);
    g.fill();
    g.fillStyle = pal.text;
    g.font = '700 11.5px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText(fitText(g, st.kDropdownLabel, pW - 34), pX + 19, cyTop + 17.5);
    g.strokeStyle = pal.accent;
    g.lineWidth = 1.5;
    g.lineCap = "round";
    g.lineJoin = "round";
    g.beginPath();
    g.moveTo(pX + pW - 15, cyTop + 11);
    g.lineTo(pX + pW - 11.5, cyTop + 15);
    g.lineTo(pX + pW - 8, cyTop + 11);
    g.stroke();
  } else {
    g.fillStyle = pal.text;
    g.font = '800 13.5px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText("猜你喜欢", cx0, cyTop + 17);

    const pX = 252;
    const pW = 228;
    const pH = 26;
    roundRect(g, pX, cyTop, pW, pH, 13);
    g.fillStyle = pal.accentSoft;
    g.fill();
    g.fillStyle = pal.accent;
    g.beginPath();
    g.arc(pX + 11, cyTop + 13, 3.2, 0, Math.PI * 2);
    g.fill();
    g.fillStyle = pal.text;
    g.font = '700 11.5px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText(fitText(g, st.qDropdownLabel, pW - 36), pX + 19, cyTop + 17.5);
    g.strokeStyle = pal.accent;
    g.lineWidth = 1.5;
    g.lineCap = "round";
    g.lineJoin = "round";
    g.beginPath();
    g.moveTo(pX + pW - 15, cyTop + 11);
    g.lineTo(pX + pW - 11.5, cyTop + 15);
    g.lineTo(pX + pW - 8, cyTop + 11);
    g.stroke();

    for (let b = 0; b < 4; b++) {
      const bh = 4.5 + b * 3.1;
      const active = b < 3 || Math.sin(st.nowMs * 0.004) > -0.2;
      roundRect(g, 524 + b * 7.8, cyTop + 21 - bh, 4, bh, 1.8);
      g.fillStyle = active ? (b >= 2 ? pal.accent : pal.accentLight) : pal.wellBg;
      g.fill();
    }
  }

  // Track title & subtitle
  const maxW = 382;
  if (st.source === "Y" && st.isFetching) {
    g.fillStyle = pal.text;
    g.font = '800 18px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText("正在调频拉取下一首…", cx0, 106);
    for (let i = 0; i < 14; i++) {
      const bh = 3 + Math.abs(Math.sin(st.nowMs * 0.011 + i * 0.52)) * 9;
      roundRect(g, cx0 + i * 11, 126 - bh / 2, 5, bh, 2.5);
      g.fillStyle = createSourceLinear(g, pal, cx0, 120, cx0 + 160, 132);
      g.globalAlpha = 0.65;
      g.fill();
      g.globalAlpha = 1;
    }
  } else {
    g.fillStyle = pal.text;
    g.font = '800 20px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText(fitText(g, st.trackTitle || "点击播放开启 FM 电台", maxW), cx0, 105);

    g.fillStyle = pal.sub;
    g.font = '600 13px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif';
    g.fillText(fitText(g, st.trackSubtitle || "选择频道或场景开始收听", maxW), cx0, 127);
  }

  // 3 spherical hardware buttons
  const btnY = 176;
  const playBg = createSourceLinear(g, pal, cx0 + 50, btnY - 22, cx0 + 94, btnY + 22);
  if (st.source === "Y") {
    drawCircleControl(
      g,
      hitRegions,
      st.pressKey,
      "skip",
      cx0 + 19,
      btnY,
      18.5,
      pal.keyBg,
      pal.keyFg,
      (ctx, x, y) => drawBrokenHeartGlyph(ctx, x, y, st.dark),
    );
  } else if (st.source === "K") {
    drawCircleControl(
      g,
      hitRegions,
      st.pressKey,
      "prev",
      cx0 + 19,
      btnY,
      18.5,
      pal.keyBg,
      pal.keyFg,
      drawPrevGlyph,
    );
  } else {
    drawCircleControl(
      g,
      hitRegions,
      st.pressKey,
      "q_cycle",
      cx0 + 19,
      btnY,
      18.5,
      pal.keyBg,
      pal.keyFg,
      drawRefreshGlyph,
    );
  }

  drawCircleControl(
    g,
    hitRegions,
    st.pressKey,
    "play",
    cx0 + 72,
    btnY,
    22,
    playBg,
    "#ffffff",
    (ctx, x, y) => drawPlayPauseGlyph(ctx, x, y, st.isPlaying),
    true,
    pal.btnShadow,
  );

  drawCircleControl(
    g,
    hitRegions,
    st.pressKey,
    "next",
    cx0 + 125,
    btnY,
    18.5,
    pal.accentSoft,
    pal.accent,
    drawNextGlyph,
  );

  // DJ Crossfader volume switch
  drawDjVolumeFader(g, pal, st, hitRegions);
}

export function renderDesktopFmRadio(
  ctx: CanvasRenderingContext2D,
  dpr: number,
  st: RadioRenderState,
): RadioHitRegion[] {
  const hitRegions: RadioHitRegion[] = [];
  ctx.save();
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, RADIO_LOGICAL_WIDTH, RADIO_LOGICAL_HEIGHT);

  const pal = getRadioPalette(st.source, st.dark);
  drawDesktopCabinet(ctx, pal, st);
  drawCdStage(ctx, pal, st, 96, 128);
  drawCenterStage(ctx, pal, st, hitRegions);

  ctx.restore();
  return hitRegions;
}
