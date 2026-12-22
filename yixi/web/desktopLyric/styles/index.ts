import type { DesktopLyricStyleId } from "../../../src/types/desktopLyric";
import { DesktopDefaultDomRenderer } from "../DesktopDefaultDomRenderer";
import { LyricCanvasRenderer } from "../LyricCanvasRenderer";
import { BounceLyricRenderer } from "./bounceStyle";
import { InkFlowLyricRenderer } from "./inkFlowStyle";
import { NeonFlowLyricRenderer } from "./neonFlowStyle";
import { OceanLyricRenderer } from "./oceanStyle";
import { ParticleLyricRenderer } from "./particleStyle";
import { SpotlightLyricRenderer } from "./spotlightStyle";
import { TypewriterLyricRenderer } from "./typewriterStyle";
import type { IDesktopLyricRenderer } from "./types";

export type { IDesktopLyricRenderer } from "./types";

export function createDesktopLyricRenderer(
  styleId: DesktopLyricStyleId | undefined,
  canvas: HTMLCanvasElement,
  liveRegion: HTMLElement,
  domStage?: HTMLElement | null,
): IDesktopLyricRenderer {
  if (styleId === "default" || !styleId) {
    if (domStage) {
      return new DesktopDefaultDomRenderer(canvas, domStage, liveRegion);
    }
    return new LyricCanvasRenderer(canvas, liveRegion);
  }
  switch (styleId) {
    case "typewriter":
      return new TypewriterLyricRenderer(canvas, liveRegion);
    case "ink":
      return new InkFlowLyricRenderer(canvas, liveRegion);
    case "bounce":
      return new BounceLyricRenderer(canvas, liveRegion);
    case "spotlight":
      return new SpotlightLyricRenderer(canvas, liveRegion);
    case "neon":
      return new NeonFlowLyricRenderer(canvas, liveRegion);
    case "ocean":
      return new OceanLyricRenderer(canvas, liveRegion);
    case "particle":
      return new ParticleLyricRenderer(canvas, liveRegion);
    default:
      return domStage
        ? new DesktopDefaultDomRenderer(canvas, domStage, liveRegion)
        : new LyricCanvasRenderer(canvas, liveRegion);
  }
}
