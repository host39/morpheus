import type { NightDetails } from "#web/generated/NightDetails.ts";
import type { Stage } from "#web/generated/Stage.ts";
import type { StageSpan } from "#web/generated/StageSpan.ts";

/** One reading covers this time. */
export const STEP_MS = 30_000;

export interface Block {
  state: Stage;
  startMs: number;
  endMs: number;
}

export function isAsleep(stage: Stage): boolean {
  return stage !== "awake" && stage !== "unknown";
}

/** Joins neighbors with the same stage. `simple` shows every kind of sleep as `asleep`. */
export function toBlocks(spans: StageSpan[], simple: boolean): Block[] {
  const blocks: Block[] = [];
  for (const { stage, interval } of spans) {
    const state = simple && isAsleep(stage) ? "asleep" : stage;
    const last = blocks.at(-1);
    if (last?.state === state) last.endMs = interval.endMs;
    else blocks.push({ state, ...interval });
  }
  return blocks;
}

/** The start and end of the time in bed, in milliseconds since the night started. */
export function findBed(spans: StageSpan[], night: NightDetails["night"]): [number, number] {
  const first = spans[0];
  const last = spans.at(-1);
  if (first && last) return [first.interval.startMs, last.interval.endMs];
  return [
    night.correction.intoBedMs ?? 0,
    night.correction.outOfBedMs ?? night.endedAtMs - night.startedAtMs,
  ];
}

/** Average of a continuous stretch of readings, with the original epoch range (end exclusive). */
interface ReadingGroup {
  start: number;
  end: number;
  value: number;
}

/** Fit readings to the plot without averaging or drawing across a gap. */
export function condense(values: (number | null)[], target: number): ReadingGroup[][] {
  const size = Math.max(1, Math.ceil(values.length / target));
  return findRuns(values).map((run) => {
    const groups: ReadingGroup[] = [];
    for (let offset = 0; offset < run.values.length; offset += size) {
      const readings = run.values.slice(offset, offset + size);
      const start = run.start + offset;
      groups.push({
        start,
        end: start + readings.length,
        value: readings.reduce((sum, value) => sum + value, 0) / readings.length,
      });
    }
    return groups;
  });
}

/** Runs of known values with the position of the first one, so that a line breaks at a gap. */
export function findRuns(values: (number | null)[]): { start: number; values: number[] }[] {
  const runs: { start: number; values: number[] }[] = [];
  let open = false;
  values.forEach((value, position) => {
    if (value === null) {
      open = false;
      return;
    }
    if (open) runs.at(-1)?.values.push(value);
    else runs.push({ start: position, values: [value] });
    open = true;
  });
  return runs;
}

/** Round steps in minutes so that at most `most` marks fit into `length` minutes. */
export function pickStep(length: number, most: number): number {
  return [15, 30, 60, 120, 180, 240, 360].find((step) => length / step <= most) ?? 720;
}

/** Multiples of `step` from `start` to `end`. */
export function listMarks(start: number, end: number, step: number): number[] {
  const marks = [];
  for (let mark = Math.ceil(start / step) * step; mark <= end; mark += step) marks.push(mark);
  return marks;
}
