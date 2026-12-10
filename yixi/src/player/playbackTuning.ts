/** speedStep 与 PM 一致，以整数 5..15 表示 0.5..1.5 倍。 */
export const PLAYBACK_TUNING_SETTING_KEY = "playback-tuning-setting";
export type PlaybackTuningConfig = { enabled: boolean; speedStep: number; pitchSemitones: number };
export const DEFAULT_PLAYBACK_TUNING: Readonly<PlaybackTuningConfig> = Object.freeze({enabled:false,speedStep:10,pitchSemitones:0});
export type PlaybackTuningTarget = { speed: number; pitchSemitones: number; pitchRatio: number };
function integer(value: unknown, fallback: number, min: number, max: number) {
  return typeof value === "number" && Number.isFinite(value) ? Math.min(max,Math.max(min,Math.round(value))) : fallback;
}
export function normalizePlaybackTuning(value?: Partial<PlaybackTuningConfig>|null): PlaybackTuningConfig {
  return {enabled:value?.enabled===true,speedStep:integer(value?.speedStep,10,5,15),pitchSemitones:integer(value?.pitchSemitones,0,-5,5)};
}
export function resolvePlaybackTuning(value: Partial<PlaybackTuningConfig>|null|undefined, roomActive: boolean): PlaybackTuningTarget {
  const config=normalizePlaybackTuning(value);
  if(!config.enabled||roomActive)return {speed:1,pitchSemitones:0,pitchRatio:1};
  return {speed:config.speedStep/10,pitchSemitones:config.pitchSemitones,pitchRatio:2**(config.pitchSemitones/12)};
}
export function normalizeMediaPlaybackRate(value: unknown):number {
  return typeof value==="number"&&Number.isFinite(value)?Math.max(.5,Math.min(1.5,value)):1;
}
