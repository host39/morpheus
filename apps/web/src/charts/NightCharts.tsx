import { type KeyboardEvent, type PointerEvent, type ReactNode, useState } from "react";
import {
  condense,
  findRuns,
  isAsleep,
  listMarks,
  pickStep,
  STEP_MS,
  toBlocks,
} from "#web/charts/spans.ts";
import { useWidth } from "#web/charts/useWidth.ts";
import {
  clockMinutes,
  formatDuration,
  formatHour,
  formatTime,
  NO_DATA,
  STAGE_LABELS,
} from "#web/format.ts";
import type { NightDetails } from "#web/generated/NightDetails.ts";
import type { NightEventKind } from "#web/generated/NightEventKind.ts";
import type { NightReport } from "#web/generated/NightReport.ts";
import type { SoundKind } from "#web/generated/SoundKind.ts";
import type { Stage } from "#web/generated/Stage.ts";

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

interface Scale {
  startMs: number;
  endMs: number;
  width: number;
  x: (atMs: number) => number;
}

/** Everything the phone measured in one night, on one time axis with one cursor. */
export function NightCharts({ details, report }: { details: NightDetails; report: NightReport }) {
  const { night, day, rings } = details;
  const { spans } = report.estimate;
  const { activity, lux, noise, heartRates, fromWrist } = report.readings;
  const [area, width] = useWidth<HTMLDivElement>();
  const [cursorMs, setCursorMs] = useState<number | null>(null);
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

  return (
    <div className="night-charts">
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
        onPointerLeave={() => setCursorMs(null)}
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

      <ChartRow
        name="Sleep Stages"
        kind="Estimate"
        value={
          span &&
          `${STAGE_LABELS[span.stage]}${span.basis === "correction" ? ", Edited" : span.basis === "nothing" ? "" : `, ${span.confidence}% Sure`}`
        }
        missing={hasStages ? null : (without ?? "The phone reported no movement.")}
      >
        <Hypnogram scale={scale} report={report} />
      </ChartRow>
      <ChartRow
        name="Movement"
        kind="Measured"
        value={read(
          activity,
          (value) =>
            `${Math.round(value * 100)}%, ${position !== null && fromWrist[position] ? "Watch" : "Phone"}`,
        )}
        range="Share Of The Night's Highest"
        missing={findMissing(activity, without, "The phone reported no movement.")}
      >
        <Series scale={scale} values={activity} highest={1} color="movement" bars />
      </ChartRow>
      <ChartRow
        name="Heart Rate"
        kind="Measured"
        value={read(heartRates, (value) => `${Math.round(value)} Beats A Minute`)}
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
      <ChartRow
        name="Light"
        kind="Measured"
        value={read(lux, (value) => `${value < 10 ? value.toFixed(1) : Math.round(value)} Lux`)}
        range={`Up To ${Math.round(highestLux)} Lux`}
        missing={findMissing(lux, without, "The sensor was covered, or this phone has none.")}
      >
        <Series scale={scale} values={lux} highest={highestLux} color="lux" />
      </ChartRow>
      <ChartRow
        name="Noise"
        kind="Measured"
        value={read(noise, (value) => `+${Math.round(value)} dB`)}
        range={`Up To +${Math.round(highestNoise)} dB Over The Quietest`}
        missing={findMissing(noise, without, "The microphone was off.")}
      >
        <Series scale={scale} values={noise} highest={highestNoise} color="noise" />
      </ChartRow>
      <ChartRow name="Events" kind="Measured" missing={null}>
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
      </ChartRow>
      <ul className="legend">
        <li className="noise">Sound</li>
        <li className="event">Phone, Charger Or Watch Moved</li>
        <li className="ring">Alarm Rang</li>
      </ul>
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
  kind: "Estimate" | "Measured";
  value?: string;
  range?: string;
  missing: string | null;
  children: ReactNode;
}) {
  return (
    <figure className="chart-row">
      <figcaption>
        <b>{props.name}</b>
        <span>{props.kind}</span>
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
  const values = condense(props.values, Math.max(1, Math.floor(scale.width / (bars ? 4 : 2))));
  const slot = scale.width / values.length;
  const y = (value: number) =>
    SERIES_HEIGHT - 1 - (Math.max(0, value - lowest) / (highest - lowest)) * (SERIES_HEIGHT - 6);
  return (
    <svg width={scale.width} height={SERIES_HEIGHT} aria-hidden="true">
      <line className="base" x1={0} x2={scale.width} y1={SERIES_HEIGHT} y2={SERIES_HEIGHT} />
      {bars
        ? values.map((value, position) =>
            value === null ? null : (
              <rect
                // biome-ignore lint/suspicious/noArrayIndexKey: the position is the time
                key={position}
                className={`${color} fill`}
                x={position * slot}
                y={y(value)}
                width={Math.max(1, slot - 1)}
                height={SERIES_HEIGHT - y(value)}
              />
            ),
          )
        : findRuns(values).map((run) => (
            <polyline
              key={run.start}
              className={`${color} line`}
              points={run.values
                .map((value, offset) => `${(run.start + offset + 0.5) * slot},${y(value)}`)
                .join(" ")}
            />
          ))}
    </svg>
  );
}

/** Shares of the time asleep, which add up to the whole. */
export function StageShares({ report }: { report: NightReport }) {
  const { lightShare, deepShare, remShare, lightSeconds, deepSeconds, remSeconds } =
    report.estimate.statistics;
  const known = report.estimate.spans.some(({ stage }) => isAsleep(stage) && stage !== "asleep");
  if (!known) return <p className="hint">Stages need readings of the phone.</p>;
  const parts = [
    { stage: "light", share: lightShare ?? 0, seconds: lightSeconds },
    { stage: "deep", share: deepShare ?? 0, seconds: deepSeconds },
    { stage: "rem", share: remShare ?? 0, seconds: remSeconds },
  ] as const;
  return (
    <>
      <div className="shares" aria-hidden="true">
        {parts.map((part) => (
          <span key={part.stage} className={part.stage} style={{ flexGrow: part.share }} />
        ))}
      </div>
      <ul className="legend values">
        {parts.map((part) => (
          <li key={part.stage} className={part.stage}>
            {STAGE_LABELS[part.stage]}
            <b>{Math.round(part.share)}%</b>
            <span>{formatDuration(part.seconds)}</span>
          </li>
        ))}
      </ul>
    </>
  );
}
