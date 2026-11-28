import type { DesktopLyricLine } from "../../../src/types/desktopLyric";
import { colorWithAlpha } from "../../../src/lyricStyles/lyricEffectDrawing";
import { desktopEffectLayout } from "../../../src/lyricStyles/desktopEffectLayout";
import { drawLyricStyleEffect } from "../../../src/lyricStyles/lyricStyleEffects";
import type { SecondaryLineStyle } from "../secondaryLyric";
import { DesktopLyricCanvasBase, type AlignedLineLayout } from "./shared";

export class TypewriterLyricRenderer extends DesktopLyricCanvasBase {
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
      variant: "desktop",
    });
    ctx.restore();
  }
}
