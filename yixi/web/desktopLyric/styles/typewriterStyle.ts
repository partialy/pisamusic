import type { DesktopLyricLine } from "../../../src/types/desktopLyric";
import { colorWithAlpha } from "../../../src/lyricStyles/lyricEffectDrawing";
import { desktopEffectLayout } from "../../../src/lyricStyles/desktopEffectLayout";
import { drawLyricStyleEffect } from "../../../src/lyricStyles/lyricStyleEffects";
import type { PlayerEffectStyleId } from "../../../src/lyricStyles/playerLyricConfig";
import type { SecondaryLineStyle } from "../secondaryLyric";
import { DesktopLyricCanvasBase, type AlignedLineLayout } from "./shared";

export class TypewriterLyricRenderer extends DesktopLyricCanvasBase {
  protected override getSecondaryEffectStyleId(): PlayerEffectStyleId {
    return "typewriter";
  }

  protected override hasContinuousAnimation(params: {
    posMs: number;
    elapsedInLine: number;
    layout: AlignedLineLayout;
    isWordMode: boolean;
  }): boolean {
    const style = this.setting.styles.typewriter;
    if (!style.showCursor) return false;
    const timeline = params.isWordMode ? params.posMs : params.elapsedInLine;
    const finishAt = params.isWordMode
      ? params.layout.endTimeMs + 280
      : Math.max(100, style.lineRevealDurationMs) + 460;
    return timeline <= finishAt;
  }

  protected override computeTargetCameraX(
    layout: AlignedLineLayout,
    posMs: number,
    elapsedInLine: number,
    isWordMode: boolean,
    activeInterlude: boolean,
  ): number {
    if (activeInterlude) {
      return layout.totalWidth <= this.cssWidth ? (this.cssWidth - layout.totalWidth) / 2 : 0;
    }
    const chars = layout.chars;
    const revealMs = Math.max(100, this.setting.styles.typewriter.lineRevealDurationMs);
    let shownWidth = 0;
    for (let i = 0; i < chars.length; i++) {
      const elapsed = isWordMode
        ? posMs - chars[i].startTimeMs
        : elapsedInLine - (i * revealMs) / Math.max(1, chars.length);
      if (elapsed >= 0) {
        shownWidth += chars[i].width;
      } else {
        break;
      }
    }
    const rightPadding = this.setting.styles.typewriter.showCursor ? 24 : 12;
    return shownWidth + rightPadding <= this.cssWidth
      ? (this.cssWidth - shownWidth) / 2
      : this.cssWidth - shownWidth - rightPadding;
  }

  protected override getEmptyColor(): string {
    return this.setting.styles.typewriter.textColor;
  }

  protected override getSecondaryStyle(): SecondaryLineStyle {
    const style = this.setting.styles.typewriter;
    return {
      baseColor: colorWithAlpha(style.textColor, 0.45),
      highlightColor: style.textColor,
      highlightColors: [style.textColor, style.latestGlowColor],
    };
  }

  protected override renderFrame(params: {
    ctx: CanvasRenderingContext2D;
    lineIndex: number;
    line: DesktopLyricLine;
    layout: AlignedLineLayout;
    posMs: number;
    elapsedInLine: number;
    lineDuration: number;
    baselineY: number;
    isWordMode: boolean;
  }): void {
    const { ctx, layout, posMs, elapsedInLine, lineDuration, baselineY, isWordMode } = params;
    ctx.save();
    ctx.translate(this.cameraX, 0);
    drawLyricStyleEffect("typewriter", this.setting.styles.typewriter, {
      ctx,
      layout: desktopEffectLayout(layout, baselineY, this.cssHeight),
      font: {
        fontSize: this.setting.fontSize,
        fontFamily: this.setting.fontFamily,
        fontWeight: this.setting.fontWeight,
        shadowEnabled: true,
        autoOutline: this.setting.autoOutline,
      },
      positionMs: posMs,
      elapsedMs: elapsedInLine,
      durationMs: lineDuration,
      wordMode: isWordMode,
      viewportWidth: this.cssWidth,
      variant: "player",
    });
    ctx.restore();
  }
}
