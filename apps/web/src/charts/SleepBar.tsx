import type { CSSProperties } from "react";
import { findBed, toBlocks } from "#web/charts/spans.ts";
import { clockMinutes } from "#web/format.ts";
import type { NightOverview } from "#web/generated/NightOverview.ts";

/** Minutes since noon at the edges of a time axis. */
export interface Axis {
  start: number;
  end: number;
}

export function place(axis: Axis, start: number, end = start): CSSProperties {
  const length = axis.end - axis.start;
  return {
    left: `${((start - axis.start) / length) * 100}%`,
    width: end === start ? undefined : `${((end - start) / length) * 100}%`,
  };
}

/** Where the time in bed lies on the clock, in minutes since noon of its day. */
export function findBedMinutes({ night, day, estimate }: NightOverview): Axis {
  const [startMs, endMs] = findBed(estimate?.spans ?? [], night);
  const start = clockMinutes(night.startedAtMs + startMs, night, day);
  return { start, end: start + (endMs - startMs) / 60_000 };
}

/** One night on the clock. The row around it says the same in words. */
export function SleepBar({ overview, axis }: { overview: NightOverview; axis: Axis }) {
  const { night, estimate, rings } = overview;
  const bed = findBedMinutes(overview);
  const [bedMs] = findBed(estimate?.spans ?? [], night);
  const toMinutes = (atMs: number) => bed.start + (atMs - bedMs) / 60_000;
  const measured = night.source === "recorded";
  return (
    <span className="sleep-bar" aria-hidden="true">
      <span className="bed" style={place(axis, bed.start, bed.end)} />
      {toBlocks(estimate?.spans ?? [], true).map((block) => (
        <span
          key={block.startMs}
          className={`block ${block.state}`}
          data-outline={!measured && block.state === "asleep"}
          style={place(axis, toMinutes(block.startMs), toMinutes(block.endMs))}
        />
      ))}
      {rings.map((ring) => (
        <span
          key={ring.startedAtMs}
          className="ring"
          style={place(axis, toMinutes(ring.startedAtMs - night.startedAtMs))}
        />
      ))}
    </span>
  );
}

export function SleepLegend() {
  return (
    <ul className="legend">
      <li className="asleep">Asleep</li>
      <li className="awake">Awake</li>
      <li className="bed">In Bed</li>
      <li className="unknown">No Readings</li>
      <li className="outline">Entered Without Sensors</li>
      <li className="ring">Alarm Rang</li>
    </ul>
  );
}
