/** What the pages say about the alarms, the source and the corrections of a night. */

import { formatTime } from "#web/format.ts";
import type { Alarm } from "#web/generated/Alarm.ts";
import type { Night } from "#web/generated/Night.ts";
import type { NightSource } from "#web/generated/NightSource.ts";
import type { Ring } from "#web/generated/Ring.ts";

type Facts = [name: string, value: string][];

const CHALLENGES: Record<Alarm["challenge"], string> = {
  arithmetic: "Arithmetic",
  memory: "Memory Game",
  barcode: "Barcode",
};

export const SOURCE_LABELS: Record<NightSource, string> = {
  recorded: "Recorded By The Phone",
  manual: "Entered By Hand",
  phone_use: "Found From Phone Use",
};

/** `alarm` is null where only the ring is known, for example once the alarm is deleted. */
export function describeRing(ring: Ring, alarm: Alarm | null, night: Night): Facts {
  const time = (atMs: number) => formatTime(atMs, night);
  const early = ring.scheduledAtMs - ring.startedAtMs > 60_000;
  const dismissedWith =
    alarm && (alarm.challengeUse === "dismiss" || alarm.challengeUse === "both")
      ? ` · ${CHALLENGES[alarm.challenge]}`
      : "";
  const outcomes = {
    dismissed: `Dismissed ${time(ring.endedAtMs)}${dismissedWith}`,
    stopped: `Stopped Without The Task ${time(ring.endedAtMs)}`,
    missed: `Missed, Silent From ${time(ring.endedAtMs)}`,
  };
  return [
    ["Set For", `${time(ring.scheduledAtMs)}${alarm?.label ? ` · ${alarm.label}` : ""}`],
    ["Rang", `${time(ring.startedAtMs)}${early ? " · Early, In Light Sleep" : ""}`],
    ["Snoozes", alarm ? `${ring.snoozes} Of ${alarm.snoozeLimit}` : String(ring.snoozes)],
    ["Outcome", outcomes[ring.outcome]],
    ["Awake Checks", ring.checks === 0 ? "None" : String(ring.checks)],
  ];
}

export function listCorrections(night: Night): Facts {
  const { correction } = night;
  const time = (atMs: number) => formatTime(night.startedAtMs + atMs, night);
  const moved: [string, number | null][] = [
    ["Into Bed", correction.intoBedMs],
    ["Fell Asleep", correction.fellAsleepMs],
    ["Woke Up", correction.wokeUpMs],
    ["Out Of Bed", correction.outOfBedMs],
  ];
  return [
    ...moved.flatMap(
      ([name, atMs]): Facts => (atMs === null ? [] : [[name, `Set To ${time(atMs)}`]]),
    ),
    ...correction.awakeEdits.map(({ awake, interval }): [string, string] => [
      awake ? "Marked Awake" : "Marked Asleep",
      `${time(interval.startMs)} To ${time(interval.endMs)}`,
    ]),
  ];
}
