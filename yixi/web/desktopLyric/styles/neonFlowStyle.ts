import type { DesktopLyricLine } from "../../../src/types/desktopLyric";
import { desktopEffectLayout } from "../../../src/lyricStyles/desktopEffectLayout";
import { drawLyricStyleEffect } from "../../../src/lyricStyles/lyricStyleEffects";
import type { PlayerEffectStyleId } from "../../../src/lyricStyles/playerLyricConfig";
import type { SecondaryLineStyle } from "../secondaryLyric";
import { DesktopLyricCanvasBase, type AlignedLineLayout } from "./shared";

export class NeonFlowLyricRenderer extends DesktopLyricCanvasBase {
  protected override getSecondaryEffectStyleId(): PlayerEffectStyleId {
    return "neon";
  }

  protected override hasContinuousAnimation(): boolean {
    return this.setting.styles.neon.flowSpeed > 0;
  }

  protected override getEmptyColor(): string {
    return this.setting.styles.neon.unlitColor;
  }

  protected override getSecondaryStyle(): SecondaryLineStyle {
    const style = this.setting.styles.neon;
    return {
      baseColor: style.unlitColor,
      highlightColor: style.colorMid,
      highlightColors: [style.colorStart, style.colorMid, style.colorEnd],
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
    drawLyricStyleEffect("neon", this.setting.styles.neon, {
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
