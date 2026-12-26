import {
  Fragment,
  type KeyboardEvent,
  type PointerEvent,
  type ReactNode,
  useId,
  useState,
} from "react";
import {
  GraphArrangement,
  graphNames,
  readGraphArrangement,
  saveGraphArrangement,
} from "#web/charts/GraphArrangement.tsx";
import { MilestonePlot, MilestoneText, nightMilestones } from "#web/charts/NightMilestones.tsx";
import { condense, listMarks, pickStep, STEP_MS, toBlocks } from "#web/charts/spans.ts";
import { useWidth } from "#web/charts/useWidth.ts";
import {
  clockMinutes,
  formatDuration,
  formatHour,
  formatShare,
  formatTime,
  NO_DATA,
  STAGE_LABELS,
} from "#web/format.ts";
import type { NightDetails } from "#web/generated/NightDetails.ts";
import type { NightEventKind } from "#web/generated/NightEventKind.ts";
import type { NightReport } from "#web/generated/NightReport.ts";
import type { SoundKind } from "#web/generated/SoundKind.ts";
import type { Stage } from "#web/generated/Stage.ts";
import { Table } from "#web/parts/Table.tsx";

/** Keeps a dark or quiet night from filling its graph with noise. */
const LOWEST_LUX_RANGE = 10;
const LOWEST_NOISE_RANGE = 20;

/** Stages from the top of the hypnogram to the bottom. */
const LEVELS: Stage[] = ["awake", "rem", "light", "deep"];
const LEVEL_HEIGHT = 30;
const SERIES_HEIGHT = 64;
/** Bottom and smallest top of the heart rate graph, in beats per minute. */
const LOWEST_HEART_RATE = 30;
const HIGHEST_HEART_RATE = 90;

export const SOUND_LABELS: Record<SoundKind, string> = {
  snoring: "Snoring",
  coughing: "Coughing",
  talking: "Talking",
  noise: "Noise",
};

export const EVENT_LABELS: Record<NightEventKind, string> = {
  screen_on: "Screen On",
  unlocked: "Phone Unlocked",
  picked_up: "Phone Picked Up",
  charger_connected: "Charger Connected",
  charger_disconnected: "Charger Disconnected",
  paused: "Paused",
  resumed: "Resumed",
  watch_removed: "Watch Taken Off",
  watch_worn: "Watch Put On",
};

const READINGS_PER_PAGE = 60;
const showMovement = (value: number, fromWrist: boolean) =>
  `${Math.round(value * 100)}%, ${fromWrist ? "Watch" : "Phone"}`;
const showHeartRate = (value: number) => `${Math.round(value)} Beats A Minute`;
const showLight = (value: number) => `${value < 10 ? value.toFixed(1) : Math.round(value)} Lux`;
const showNoise = (value: number) => `+${Math.round(value)} dB`;

interface Scale {
  startMs: number;
  endMs: number;
  width: number;
  x: (atMs: number) => number;
}

/** Everything the phone measured in one night, on one time axis with one cursor. */
export function NightCharts({ details, report }: { details: NightDetails; report: NightReport }) {
  const { night, day, rings } = details;
  const { spans, statistics } = report.estimate;
  const { activity, lux, noise, heartRates, fromWrist } = report.readings;
  const [area, width] = useWidth<HTMLDivElement>();
  const [cursorMs, setCursorMs] = useState<number | null>(null);
  const [arrangement, setArrangement] = useState(readGraphArrangement);
  const startMs = spans[0]?.interval.startMs ?? 0;
  const endMs = spans.at(-1)?.interval.endMs ?? 0;
  const length = endMs - startMs;
  if (length === 0) return <p className="hint">This night has no time in bed.</p>;

  const scale: Scale = {
    startMs,
    endMs,
    width,
    x: (atMs) => ((atMs - startMs) / length) * width,
  };
  const position = cursorMs === null ? null : Math.floor((cursorMs - startMs) / STEP_MS);
  const read = (values: (number | null)[], show: (value: number) => string) => {
    if (position === null) return "";
    const value = values[position];
    return value === null || value === undefined ? NO_DATA : show(value);
  };
  const span = spans.find(
    ({ interval }) =>
      cursorMs !== null && interval.startMs <= cursorMs && cursorMs < interval.endMs,
  );

  const move = (atMs: number) => setCursorMs(Math.min(Math.max(atMs, startMs), endMs - STEP_MS));
  const point = (event: PointerEvent<HTMLDivElement>) => {
    const box = area.current?.getBoundingClientRect();
    if (box) move(startMs + ((event.clientX - box.left) / box.width) * length);
  };
  const press = (event: KeyboardEvent) => {
    const steps: Record<string, number> = { ArrowLeft: -10, ArrowRight: 10 };
    const step = steps[event.key];
    if (step === undefined) return;
    event.preventDefault();
    move((cursorMs ?? startMs) + step * STEP_MS);
  };

  const bedMinutes = clockMinutes(night.startedAtMs + startMs, night, day);
  const step = pickStep(length / 60_000, Math.max(2, Math.floor(width / 90)));
  const marks = listMarks(bedMinutes, bedMinutes + length / 60_000, step).map((minutes) => ({
    minutes,
    atMs: startMs + (minutes - bedMinutes) * 60_000,
  }));
  const hasStages = spans.some(({ stage }) => LEVELS.includes(stage) && stage !== "awake");
  const highestLux = Math.max(LOWEST_LUX_RANGE, ...lux.map((value) => value ?? 0));
  const highestNoise = Math.max(LOWEST_NOISE_RANGE, ...noise.map((value) => value ?? 0));
  const highestRate = Math.max(HIGHEST_HEART_RATE, ...heartRates.map((value) => value ?? 0));
  const { average, lowest } = report.heart;
  const without = night.source === "recorded" ? null : "Entered without sensors.";
  const milestones = nightMilestones(startMs, statistics);

  const rows = {
    stages: (
      <ChartRow
        name={graphNames.stages}
        kind="Estimate"
        value={
          span &&
          `${STAGE_LABELS[span.stage]}${span.basis === "correction" ? ", Edited" : span.basis === "nothing" ? "" : `, ${span.confidence}% Sure`}`
        }
        missing={hasStages ? null : (without ?? "The phone reported no movement.")}
      >
        <Hypnogram scale={scale} report={report} />
      </ChartRow>
    ),
    movement: (
      <ChartRow
        name={graphNames.movement}
        kind="Measured"
        value={read(activity, (value) =>
          showMovement(value, position !== null && (fromWrist[position] ?? false)),
        )}
        range="Share Of The Night's Highest"
        missing={findMissing(activity, without, "The phone reported no movement.")}
      >
        <Series scale={scale} values={activity} highest={1} color="movement" bars />
      </ChartRow>
    ),
    heart: (
      <ChartRow
        name={graphNames.heart}
        kind="Measured"
        value={read(heartRates, showHeartRate)}
        range={
          average === null
            ? "Beats A Minute"
            : `Average ${Math.round(average)}${lowest === null ? "" : `, Lowest ${Math.round(lowest)}`} While Asleep`
        }
        missing={findMissing(heartRates, without, "This needs a watch.")}
      >
        <Series
          scale={scale}
          values={heartRates}
          lowest={LOWEST_HEART_RATE}
          highest={highestRate}
          color="heart"
        />
      </ChartRow>
    ),
    light: (
      <ChartRow
        name={graphNames.light}
        kind="Measured"
        value={read(lux, showLight)}
        range={`Up To ${Math.round(highestLux)} Lux`}
        missing={findMissing(lux, without, "The sensor was covered, or this phone has none.")}
      >
        <Series scale={scale} values={lux} highest={highestLux} color="lux" />
      </ChartRow>
    ),
    noise: (
      <ChartRow
        name={graphNames.noise}
        kind="Measured"
        value={read(noise, showNoise)}
        range={`Up To +${Math.round(highestNoise)} dB Over The Quietest`}
        missing={findMissing(noise, without, "The microphone was off.")}
      >
        <Series scale={scale} values={noise} highest={highestNoise} color="noise" />
      </ChartRow>
    ),
    milestones: (
      <ChartRow name={graphNames.milestones} missing={null}>
        <MilestonePlot milestones={milestones} width={width} x={scale.x} />
      </ChartRow>
    ),
    events: (
      <ChartRow name={graphNames.events} missing={null}>
        <svg width={width} height={34} role="img" aria-label="Events, listed below">
          {report.sounds.map((sound) => (
            <rect
              key={`${sound.kind} ${sound.interval.startMs}`}
              className="noise fill"
              x={scale.x(sound.interval.startMs)}
              y={6}
              width={Math.max(3, scale.x(sound.interval.endMs) - scale.x(sound.interval.startMs))}
              height={8}
              rx={2}
            >
              <title>{SOUND_LABELS[sound.kind]}</title>
            </rect>
          ))}
          {report.events.map((event) => (
            <circle
              key={`${event.kind} ${event.atMs}`}
              className="event"
              cx={scale.x(event.atMs)}
              cy={24}
              r={4}
            >
              <title>{EVENT_LABELS[event.kind]}</title>
            </circle>
          ))}
          {rings.map(({ ring }) => (
            <rect
              key={ring.startedAtMs}
              className="ring"
              x={scale.x(ring.startedAtMs - night.startedAtMs) - 1}
              y={2}
              width={3}
              height={30}
            >
              <title>Alarm Rang</title>
            </rect>
          ))}
        </svg>
        <ul className="legend">
          <li className="noise">Sound</li>
          <li className="event">Phone, Charger Or Watch Moved</li>
          <li className="ring">Alarm Rang</li>
        </ul>
      </ChartRow>
    ),
  };
  const hasVisibleGraphs = arrangement.some(({ visible }) => visible);
  const charts = (
    <div className="night-charts" hidden={!hasVisibleGraphs}>
      <div
        className="cursor-area"
        role="slider"
        tabIndex={0}
        aria-label="Time Of The Night"
        aria-valuemin={0}
        aria-valuemax={length / STEP_MS}
        aria-valuenow={position ?? 0}
        aria-valuetext={
          cursorMs === null
            ? "No Time Picked"
            : `${formatTime(night.startedAtMs + cursorMs, night)}, ${span ? STAGE_LABELS[span.stage] : NO_DATA}`
        }
        onPointerMove={point}
        onPointerDown={point}
        onPointerCancel={() => setCursorMs(null)}
        onPointerLeave={(event) => {
          // Lifting a finger ends the pointer even when the user tapped a reading.
          if (event.pointerType !== "touch") setCursorMs(null);
        }}
        onKeyDown={press}
        ref={area}
      >
        <div className="hours">
          {marks.map((mark) => (
            <span key={mark.minutes} style={{ left: scale.x(mark.atMs) }}>
              {formatHour(mark.minutes)}
            </span>
          ))}
        </div>
        {cursorMs !== null && (
          <span className="cursor" style={{ left: scale.x(cursorMs) }}>
            <b>{formatTime(night.startedAtMs + cursorMs, night)}</b>
          </span>
        )}
      </div>

      {arrangement
        .filter(({ visible }) => visible)
        .map(({ id }) => (
          <Fragment key={id}>{rows[id]}</Fragment>
        ))}
    </div>
  );
  return (
    <>
      {charts}
      {!hasVisibleGraphs && <p className="hint">All graphs are hidden.</p>}
      <GraphArrangement
        options={arrangement}
        onChange={(options) => {
          setArrangement(options);
          saveGraphArrangement(options);
        }}
      />
      <details className="graph-explanations">
        <summary>About The Graphs</summary>
        <p className="hint">
          Sleep stages are estimated from movement and can include your corrections.
        </p>
        <p className="hint">Movement, heart rate, light and relative noise come from sensors.</p>
        <p className="hint">
          The Events graph shows recorded alarm and device events alongside estimated sound
          classifications.
        </p>
      </details>
      <MilestoneText night={night} milestones={milestones} />
    </>
  );
}

export function SensorReadings({
  night,
  report,
}: {
  night: NightDetails["night"];
  report: NightReport;
}) {
  const { readings, estimate } = report;
  const startMs = estimate.spans[0]?.interval.startMs ?? 0;
  const [expanded, setExpanded] = useState(false);
  const [sensor, setSensor] = useState("Movement");
  const [page, setPage] = useState(0);
  const id = useId();
  const sensors = new Map([
    [
      "Movement",
      {
        values: readings.activity,
        note: "Movement is a share of the night's highest reading.",
        show: (value: number, index: number) =>
          showMovement(value, readings.fromWrist[index] ?? false),
      },
    ],
    [
      "Heart Rate",
      { values: readings.heartRates, show: showHeartRate, note: "Measured by the watch." },
    ],
    ["Light", { values: readings.lux, show: showLight }],
    [
      "Noise",
      {
        values: readings.noise,
        show: showNoise,
        note: "Decibels above the quietest part of the night.",
      },
    ],
  ]);
  const selected = sensors.get(sensor);
  const total = selected?.values.length ?? 0;
  const first = page * READINGS_PER_PAGE;
  const last = Math.min(first + READINGS_PER_PAGE, total);

  return (
    <div className="sensor-readings">
      <button
        type="button"
        className="link"
        aria-expanded={expanded}
        aria-controls={id}
        onClick={() => setExpanded(!expanded)}
      >
        {expanded ? "Hide Sensor Readings" : "Show Sensor Readings As Text"}
      </button>
      <div className="sensor-reading-table" id={id} hidden={!expanded}>
        {expanded && (
          <>
            <label>
              Sensor Reading{" "}
              <select
                value={sensor}
                onChange={(event) => {
                  setSensor(event.currentTarget.value);
                  setPage(0);
                }}
              >
                {[...sensors.keys()].map((name) => (
                  <option key={name}>{name}</option>
                ))}
              </select>
            </label>
            {selected?.values.some((value) => value !== null) ? (
              <>
                {selected.note && <p className="hint">{selected.note}</p>}
                <div className="actions">
                  <button type="button" disabled={first === 0} onClick={() => setPage(page - 1)}>
                    Previous Readings
                  </button>
                  <button type="button" disabled={last === total} onClick={() => setPage(page + 1)}>
                    Next Readings
                  </button>
                </div>
                <span className="hint" role="status">
                  Readings {first + 1}–{last} of {total}
                </span>
                <Table
                  label={`${sensor} Readings`}
                  columns={["Time", sensor]}
                  rows={selected.values.slice(first, last).map((value, index) => {
                    const reading = first + index;
                    const at = night.startedAtMs + startMs + reading * STEP_MS;
                    return {
                      id: String(at),
                      cells: [
                        <time key={at} dateTime={new Date(at).toISOString()}>
                          {formatTime(at, night, "medium")}
                        </time>,
                        value === null ? NO_DATA : selected.show(value, reading),
                      ],
                    };
                  })}
                />
              </>
            ) : (
              <p className="hint" role="status">
                {NO_DATA}
              </p>
            )}
          </>
        )}
      </div>
    </div>
  );
}

function findMissing(
  values: (number | null)[],
  without: string | null,
  reason: string,
): string | null {
  return values.some((value) => value !== null) ? null : (without ?? reason);
}

function ChartRow(props: {
  name: string;
  kind?: "Estimate" | "Measured";
  value?: string;
  range?: string;
  missing: string | null;
  children: ReactNode;
}) {
  return (
    <figure className="chart-row">
      <figcaption>
        <b>{props.name}</b>
        {props.kind && <span>{props.kind}</span>}
        {props.missing === null && <output>{props.value || props.range}</output>}
      </figcaption>
      {props.missing === null ? props.children : <p className="hint">{props.missing}</p>}
    </figure>
  );
}

function Hypnogram({ scale, report }: { scale: Scale; report: NightReport }) {
  const blocks = toBlocks(report.estimate.spans, false);
  // Sleep of an unknown depth stands between light and deep.
  const level = (stage: Stage) => (stage === "asleep" ? 2.5 : LEVELS.indexOf(stage));
  const top = (stage: Stage) => level(stage) * LEVEL_HEIGHT + 8;
  return (
    <div className="hypnogram">
      <ul className="levels" aria-hidden="true">
        {LEVELS.map((stage) => (
          <li key={stage}>{STAGE_LABELS[stage]}</li>
        ))}
      </ul>
      <svg
        width={scale.width}
        height={LEVELS.length * LEVEL_HEIGHT}
        role="img"
        aria-label="Estimated stages, listed below"
      >
        {blocks.map((block, position) => {
          const x = scale.x(block.startMs);
          const width = scale.x(block.endMs) - x;
          const before = blocks[position - 1];
          if (block.state === "unknown") {
            return (
              <rect
                key={block.startMs}
                className="gap"
                x={x}
                y={1}
                width={width}
                height={LEVELS.length * LEVEL_HEIGHT - 2}
              />
            );
          }
          return (
            <g key={block.startMs}>
              {before && before.state !== "unknown" && (
                <line
                  className="step"
                  x1={x}
                  x2={x}
                  y1={top(before.state) + 7}
                  y2={top(block.state) + 7}
                />
              )}
              <rect
                className={`${block.state} fill`}
                x={x}
                y={top(block.state)}
                width={Math.max(1, width)}
                height={14}
                rx={Math.min(3, width / 2)}
              />
            </g>
          );
        })}
      </svg>
    </div>
  );
}

function Series(props: {
  scale: Scale;
  values: (number | null)[];
  lowest?: number;
  highest: number;
  color: "movement" | "heart" | "lux" | "noise";
  bars?: boolean;
}) {
  const { scale, lowest = 0, highest, color, bars } = props;
  const runs = condense(props.values, Math.max(1, Math.floor(scale.width / (bars ? 4 : 2))));
  const x = (epoch: number) => scale.x(scale.startMs + epoch * STEP_MS);
  const y = (value: number) =>
    SERIES_HEIGHT - 1 - (Math.max(0, value - lowest) / (highest - lowest)) * (SERIES_HEIGHT - 6);
  return (
    <svg width={scale.width} height={SERIES_HEIGHT} aria-hidden="true">
      <line className="base" x1={0} x2={scale.width} y1={SERIES_HEIGHT} y2={SERIES_HEIGHT} />
      {bars
        ? runs.flat().map(({ start, end, value }) => {
            const width = x(end) - x(start);
            return (
              <rect
                key={start}
                className={`${color} fill`}
                x={x(start)}
                y={y(value)}
                width={Math.min(width, Math.max(1, width - 1))}
                height={SERIES_HEIGHT - y(value)}
              />
            );
          })
        : runs.map((run) => {
            const first = run[0];
            if (!first) return null;
            if (run.length === 1) {
              return (
                <circle
                  key={first.start}
                  className={`${color} fill`}
                  cx={x((first.start + first.end) / 2)}
                  cy={y(first.value)}
                  r={1.5}
                />
              );
            }
            return (
              <polyline
                key={first.start}
                className={`${color} line`}
                points={run
                  .map(({ start, end, value }) => `${x((start + end) / 2)},${y(value)}`)
                  .join(" ")}
              />
            );
          })}
    </svg>
  );
}

/** Awake has its own denominator, so only sleep stages belong in the stacked bar. */
export function StageShares({ report }: { report: NightReport }) {
  const {
    awakeShare,
    awakeSeconds,
    lightShare,
    deepShare,
    remShare,
    lightSeconds,
    deepSeconds,
    remSeconds,
  } = report.estimate.statistics;
  const sleep =
    lightShare === null || deepShare === null || remShare === null
      ? []
      : ([
          { stage: "light", share: lightShare, seconds: lightSeconds },
          { stage: "deep", share: deepShare, seconds: deepSeconds },
          { stage: "rem", share: remShare, seconds: remSeconds },
        ] as const);
  if (sleep.length === 0 && awakeSeconds === 0) {
    return <p className="hint">No stage estimates are available.</p>;
  }
  return (
    <>
      {sleep.length > 0 && (
        <div className="shares" aria-hidden="true">
          {sleep.map((part) => (
            <span key={part.stage} className={part.stage} style={{ flexGrow: part.share }} />
          ))}
        </div>
      )}
      <ul className="legend values">
        {sleep.map((part) => (
          <li key={part.stage} className={part.stage}>
            {STAGE_LABELS[part.stage]}
            <b>{formatShare(part.share)}</b>
            <span>{formatDuration(part.seconds)}</span>
          </li>
        ))}
        {awakeShare !== null && (
          <li className="awake">
            {STAGE_LABELS.awake}
            <b>{formatShare(awakeShare)}</b>
            <span>{formatDuration(awakeSeconds)}</span>
          </li>
        )}
      </ul>
      <p className="hint">
        Light, Deep and REM are shares of sleep with a known stage. Awake is time awake divided by
        total time in bed. Gaps count only toward the total.
      </p>
      {sleep.length > 0 && (
        <p className="hint">
          Deep means long stretches of stillness and can exceed what a sleep lab measures. REM is a
          low-confidence estimate based on the usual order of stages.
        </p>
      )}
    </>
  );
}
