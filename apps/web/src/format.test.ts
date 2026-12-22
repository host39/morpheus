import assert from "node:assert/strict";
import { test } from "node:test";
import {
  clockMinutes,
  formatDuration,
  formatNight,
  formatTime,
  formatZone,
  orNoData,
} from "#web/format.ts";

const KOLKATA = { zone: "Asia/Kolkata", offsetMinutes: 330 };

test("times are those of the bedroom", () => {
  const at = Date.parse("2026-12-21T18:30:00Z");
  assert.match(formatTime(at, KOLKATA), /^(12:00.AM|00:00)$/);
  assert.equal(clockMinutes(at, KOLKATA, "2026-12-21"), 12 * 60);
  assert.equal(formatZone({ ...KOLKATA, startedAtMs: at }), "India Standard Time");
});

test("an unknown time zone falls back to the offset of the night", () => {
  const night = { zone: "Mars/Olympus", offsetMinutes: -210 };
  const at = Date.parse("2026-12-21T18:30:00Z");
  assert.equal(clockMinutes(at, night, "2026-12-21"), 3 * 60);
});

test("the clock follows daylight saving within a night", () => {
  const night = { zone: "Europe/Berlin", offsetMinutes: 60 };
  const before = clockMinutes(Date.parse("2026-03-29T00:59:00Z"), night, "2026-03-28");
  const after = clockMinutes(Date.parse("2026-03-29T01:00:00Z"), night, "2026-03-28");
  assert.equal(after - before, 61);
});

test("durations and names", () => {
  assert.equal(formatDuration(59 * 60), "59 Min");
  assert.equal(formatDuration(3_599), "1h 00m");
  assert.equal(formatDuration(-93 * 60), "1h 33m");
  assert.match(formatNight("2026-12-21", false), /^Monday Night, /);
  assert.match(formatNight("2026-12-21", true), /^Monday Nap, /);
});

test("a missing value is never a zero", () => {
  assert.equal(orNoData(null, String), "No Data");
  assert.equal(orNoData(undefined, String), "No Data");
  assert.equal(orNoData(0, String), "0");
});
