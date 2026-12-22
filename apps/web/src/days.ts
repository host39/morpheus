/** Calendar days as text such as `2026-12-22`, and ranges of them in the address of a page. */

const DAY_MS = 24 * 3_600_000;

export interface Range {
  from: string;
  to: string;
}

export function toDayNumber(day: string): number {
  return Date.parse(`${day}T00:00:00Z`) / DAY_MS;
}

export function fromDayNumber(days: number): string {
  return new Date(days * DAY_MS).toISOString().slice(0, 10);
}

export function today(now = new Date()): string {
  return fromDayNumber(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()) / DAY_MS);
}

export function countDays({ from, to }: Range): number {
  return toDayNumber(to) - toDayNumber(from) + 1;
}

export function lastDays(count: number, to = today()): Range {
  return { from: fromDayNumber(toDayNumber(to) - count + 1), to };
}

function isDay(text: string | null): text is string {
  return text !== null && /^\d{4}-\d{2}-\d{2}$/.test(text) && !Number.isNaN(toDayNumber(text));
}

/** Why a range cannot be shown, or null when it can. */
export function checkRange({ from, to }: Range, most: number): string | null {
  if (!isDay(from) || !isDay(to)) return "Pick both days.";
  if (to < from) return "The first day comes after the last one.";
  if (countDays({ from, to }) > most) return `Pick at most ${most} days.`;
  return null;
}

/** The range in the address of a page: `days`, or `from` and `to`. */
export function readRange(query: URLSearchParams, usual: number, most: number): Range {
  const from = query.get("from");
  const to = query.get("to");
  if (isDay(from) && isDay(to) && checkRange({ from, to }, most) === null) return { from, to };
  const days = Number(query.get("days"));
  return lastDays(Number.isInteger(days) && days > 0 && days <= most ? days : usual);
}
