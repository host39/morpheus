/** How values look. Every moment is shown in the time zone of the bedroom. */

import type { WayKind } from "#web/api/vault.ts";
import { toDayNumber } from "#web/days.ts";
import type { Night } from "#web/generated/Night.ts";
import type { Stage } from "#web/generated/Stage.ts";
import type { Tag } from "#web/generated/Tag.ts";

const DAY_MS = 24 * 3_600_000;

// The texts are English, so names of days are too. Other languages mostly use a 24-hour clock.
const LOCALE =
  typeof navigator !== "undefined" && navigator.language.startsWith("en")
    ? navigator.language
    : "en-GB";

const formats = new Map<string, Intl.DateTimeFormat>();

function format(at: number, options: Intl.DateTimeFormatOptions): string {
  const key = JSON.stringify(options);
  let formatter = formats.get(key);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat(LOCALE, options);
    formats.set(key, formatter);
  }
  return formatter.format(at);
}

type Zoned = Pick<Night, "zone" | "offsetMinutes">;

/** The time zone, or the offset at the start of the night for a zone this browser lacks. */
function findZone({ zone, offsetMinutes }: Zoned): string {
  try {
    new Intl.DateTimeFormat("en", { timeZone: zone });
    return zone;
  } catch {
    const sign = offsetMinutes < 0 ? "-" : "+";
    const minutes = Math.abs(offsetMinutes);
    const pad = (value: number) => String(value).padStart(2, "0");
    return `${sign}${pad(Math.floor(minutes / 60))}:${pad(minutes % 60)}`;
  }
}

export function formatTime(
  atMs: number,
  night: Zoned,
  timeStyle: "short" | "medium" = "short",
): string {
  return format(atMs, { timeStyle, timeZone: findZone(night) });
}

/** For example "India Standard Time". */
export function formatZone(night: Zoned & Pick<Night, "startedAtMs">): string {
  const parts = new Intl.DateTimeFormat("en", {
    timeZone: findZone(night),
    timeZoneName: "long",
  }).formatToParts(night.startedAtMs);
  return parts.find((part) => part.type === "timeZoneName")?.value ?? night.zone;
}

/** Minutes since noon of `day` on a clock in the bedroom. */
export function clockMinutes(atMs: number, night: Zoned, day: string): number {
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: findZone(night),
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).formatToParts(atMs);
  const read = (type: string) => Number(parts.find((part) => part.type === type)?.value);
  const local = Date.UTC(
    read("year"),
    read("month") - 1,
    read("day"),
    read("hour"),
    read("minute"),
    read("second"),
  );
  return (local - toDayNumber(day) * DAY_MS) / 60_000 - 12 * 60;
}

/** A clock time in minutes since noon. */
export function formatClock(minutes: number): string {
  return format((minutes + 12 * 60) * 60_000, { timeStyle: "short", timeZone: "UTC" });
}

/** A full hour, for example "10 PM" or "22:00". */
export function formatHour(minutes: number): string {
  return formatClock(minutes).replace(/:00(?=\s)/, "");
}

export function formatDate(day: string): string {
  return format(toDayNumber(day) * DAY_MS, { month: "short", day: "numeric", timeZone: "UTC" });
}

/** For example "Fri 19". */
export function formatShortDay(day: string): string {
  const at = toDayNumber(day) * DAY_MS;
  return `${format(at, { weekday: "short", timeZone: "UTC" })} ${Number(day.slice(8))}`;
}

/** For example "Fri, Dec 19". */
export function formatDay(day: string): string {
  return format(toDayNumber(day) * DAY_MS, {
    weekday: "short",
    month: "short",
    day: "numeric",
    timeZone: "UTC",
  });
}

/** For example "Thursday Night, Dec 18". */
export function formatNight(day: string, nap: boolean): string {
  const weekday = format(toDayNumber(day) * DAY_MS, { weekday: "long", timeZone: "UTC" });
  return `${weekday} ${nap ? "Nap" : "Night"}, ${formatDate(day)}`;
}

export function formatRange(from: string, to: string): string {
  return `${formatDate(from)} To ${formatDate(to)}, ${to.slice(0, 4)}`;
}

/** A moment by the clock of this device: "6:52 AM" today, otherwise with its date. */
export function formatMoment(at: number, now = Date.now()): string {
  const day = (moment: number) => new Date(moment).toDateString();
  const time = format(at, { timeStyle: "short" });
  if (day(at) === day(now)) return time;
  return `${format(at, { month: "short", day: "numeric" })}, ${time}`;
}

/** For example "7h 12m", or "18 Min" below one hour. */
export function formatDuration(seconds: number): string {
  const minutes = Math.round(Math.abs(seconds) / 60);
  if (minutes < 60) return `${minutes} Min`;
  return `${Math.floor(minutes / 60)}h ${String(minutes % 60).padStart(2, "0")}m`;
}

export const NO_DATA = "No Data";

/** Formats a value, or says that there is none. A missing value is never a zero. */
export function orNoData<T>(value: T | null | undefined, show: (value: T) => string): string {
  return value === null || value === undefined ? NO_DATA : show(value);
}

export function formatShare(share: number): string {
  return `${Math.round(share)}%`;
}

export const STAGE_LABELS: Record<Stage, string> = {
  awake: "Awake",
  asleep: "Asleep",
  light: "Light",
  deep: "Deep",
  rem: "REM",
  unknown: "No Readings",
};

export const WAY_LABELS: Record<WayKind, string> = {
  password: "Sign-In Password",
  passphrase: "Passphrase",
  recovery_key: "Recovery Key",
  security_key: "Security Key",
};

/** Every tag in the order of the phone. */
export const TAG_LABELS: Record<Tag, string> = {
  workout: "Workout",
  late_meal: "Late Meal",
  alcohol: "Alcohol",
  caffeine: "Caffeine",
  stress: "Stress",
  late_screen: "Late Screen",
  travel: "Travel",
  illness: "Illness",
};

export const TAGS = Object.keys(TAG_LABELS) as Tag[];

export function readTag(text: string | null): Tag | null {
  return TAGS.find((tag) => tag === text) ?? null;
}
