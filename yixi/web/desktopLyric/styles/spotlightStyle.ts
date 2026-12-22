import type { DesktopLyricLine } from "../../../src/types/desktopLyric";
import { desktopEffectLayout } from "../../../src/lyricStyles/desktopEffectLayout";
import { drawLyricStyleEffect } from "../../../src/lyricStyles/lyricStyleEffects";
import type { PlayerEffectStyleId } from "../../../src/lyricStyles/playerLyricConfig";
import type { SecondaryLineStyle } from "../secondaryLyric";
import { DesktopLyricCanvasBase, type AlignedLineLayout } from "./shared";

export class SpotlightLyricRenderer extends DesktopLyricCanvasBase {
  protected override getSecondaryEffectStyleId(): PlayerEffectStyleId {
    return "spotlight";
  }

  protected override getEmptyColor(): string {
    return this.setting.styles.spotlight.unlitColor;
  }

  protected override getSecondaryStyle(): SecondaryLineStyle {
    const style = this.setting.styles.spotlight;
    return {
      baseColor: style.unlitColor,
      highlightColor: style.sungColor,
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
    drawLyricStyleEffect("spotlight", this.setting.styles.spotlight, {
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
