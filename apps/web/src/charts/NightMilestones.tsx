import { formatTime } from "#web/format.ts";
import type { Night } from "#web/generated/Night.ts";
import type { Statistics } from "#web/generated/Statistics.ts";
import { Table } from "#web/parts/Table.tsx";

// Give each kind its own row and shape so two events at the same time stay distinguishable.
const kinds = {
  bedtime: { label: "Bedtime", y: 7, shape: "M-4 -4H4V4H-4Z" },
  sleepStart: { label: "Sleep Start", y: 19, shape: "M0 -5L5 4H-5Z" },
  awakening: { label: "Awakening", y: 31, shape: "M0 -5L5 0L0 5L-5 0Z" },
} as const;

interface Milestone {
  atMs: number;
  kind: keyof typeof kinds;
}

/** Uses the report's time in bed and events, including any corrections it applied. */
export function nightMilestones(bedtimeMs: number, statistics: Statistics): Milestone[] {
  const milestones: Milestone[] = [{ atMs: bedtimeMs, kind: "bedtime" }];
  if (statistics.fellAsleepMs !== null) {
    milestones.push({ atMs: statistics.fellAsleepMs, kind: "sleepStart" });
  }
  for (const { startMs } of statistics.awakenings) {
    milestones.push({ atMs: startMs, kind: "awakening" });
  }
  return milestones.sort((first, second) => first.atMs - second.atMs);
}

export function MilestonePlot({
  milestones,
  width,
  x,
}: {
  milestones: Milestone[];
  width: number;
  x: (atMs: number) => number;
}) {
  return (
    <>
      <svg
        className="milestone-plot"
        width={width}
        height={38}
        role="img"
        aria-label="Night Milestones"
      >
        <line className="base" x1={0} x2={width} y1={37} y2={37} />
        {milestones.map(({ atMs, kind }) => {
          const { label, y, shape } = kinds[kind];
          return (
            <path key={`${kind}-${atMs}`} d={shape} transform={`translate(${x(atMs)} ${y})`}>
              <title>{label}</title>
            </path>
          );
        })}
      </svg>
      <ul className="milestone-legend">
        {Object.values(kinds).map(({ label, shape }) => (
          <li key={label}>
            <svg width={12} height={12} viewBox="-6 -6 12 12" aria-hidden="true">
              <path d={shape} />
            </svg>
            {label}
          </li>
        ))}
      </ul>
    </>
  );
}

export function MilestoneText({ night, milestones }: { night: Night; milestones: Milestone[] }) {
  return (
    <details className="milestone-text">
      <summary>Night Milestones As Text</summary>
      <p className="hint">
        Bedtime is the start of the report. Sleep start and awakenings use the sleep estimate and
        your corrections.
      </p>
      <Table
        label="Night Milestones"
        columns={["Time", "Milestone"]}
        rows={milestones.map(({ atMs, kind }) => {
          const time = night.startedAtMs + atMs;
          return {
            id: `${kind}-${atMs}`,
            cells: [
              <time key={time} dateTime={new Date(time).toISOString()}>
                {formatTime(time, night, "medium")}
              </time>,
              kinds[kind].label,
            ],
          };
        })}
      />
    </details>
  );
}
