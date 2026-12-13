export type ScheduleSettings = {
  startupEnabled: boolean;
  dailyEnabled: boolean;
  mode: "fixed" | "window";
  startMinute: number;
  endMinute: number;
};
export type SchedulePlan = { atMillis: number; settings: ScheduleSettings; zone: string };
export const defaultSchedule: ScheduleSettings = {
  startupEnabled: false, dailyEnabled: false, mode: "fixed", startMinute: 480, endMinute: 540,
};
export function businessDay(atMillis: number): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(new Date(atMillis));
  const part = (type: string) => parts.find(p => p.type === type)?.value;
  return [part("year"), part("month"), part("day")].join("-");
}
export function nextPlan(settings: ScheduleSettings, nowMillis: number, previous?: SchedulePlan, random = Math.random): SchedulePlan | null {
  if (!settings.dailyEnabled) return null;
  const {startMinute, endMinute, mode} = settings;
  if (![startMinute, endMinute].every(v => Number.isInteger(v) && v >= 0 && v < 1440)
    || !["fixed", "window"].includes(mode) || (mode === "window" && startMinute >= endMinute)) {
    throw new Error("定时领取时间无效");
  }
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const same = previous && previous.zone === zone && previous.atMillis > nowMillis
    && (Object.keys(settings) as (keyof ScheduleSettings)[]).every(k => previous.settings[k] === settings[k]);
  if (same) return previous;
  const now = new Date(nowMillis);
  for (let offset = 0; offset <= 2; offset++) {
    const time = (minute: number) => new Date(now.getFullYear(), now.getMonth(), now.getDate() + offset,
      Math.floor(minute / 60), minute % 60).getTime();
    const first = time(startMinute), last = mode === "fixed" ? first : time(endMinute);
    if (last <= nowMillis) continue;
    const lower = Math.max(first, (Math.floor(nowMillis / 60_000) + 1) * 60_000);
    if (lower > last) continue;
    const slots = Math.floor((last - lower) / 60_000) + 1;
    const atMillis = mode === "fixed" ? first : lower + Math.min(slots - 1, Math.max(0, Math.floor(random() * slots))) * 60_000;
    return { atMillis, settings: {...settings}, zone };
  }
  throw new Error("无法计算下一次执行时间");
}
