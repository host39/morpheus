import type { ReactNode } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "#web/api/client.ts";
import { useRequest } from "#web/api/useRequest.ts";
import { EVENT_LABELS, NightCharts, SOUND_LABELS, StageShares } from "#web/charts/NightCharts.tsx";
import {
  formatDuration,
  formatNight,
  formatShare,
  formatTime,
  formatZone,
  orNoData,
  STAGE_LABELS,
  TAG_LABELS,
} from "#web/format.ts";
import type { Alarm } from "#web/generated/Alarm.ts";
import type { NightDetails } from "#web/generated/NightDetails.ts";
import type { NightReport } from "#web/generated/NightReport.ts";
import type { RingDetails } from "#web/generated/RingDetails.ts";
import type { ScorePart } from "#web/generated/ScorePart.ts";
import type { StageSpan } from "#web/generated/StageSpan.ts";
import { Figure } from "#web/parts/Figure.tsx";
import { BackIcon, LockIcon, NextIcon } from "#web/parts/icons.tsx";
import { Loading, PageHeader } from "#web/parts/Page.tsx";
import { Facts, Panel } from "#web/parts/Panel.tsx";
import { Problem } from "#web/parts/Problem.tsx";
import { Table } from "#web/parts/Table.tsx";

export function NightPage() {
  const { id } = useParams();
  const { data, error } = useRequest<{ data: NightDetails }>(`/v1/nights/${id}`);
  if (error) {
    const deleted = error instanceof ApiError && error.status === 404;
    return (
      <>
        <PageHeader title="Night" note={<Link to="/nights">All Nights</Link>} />
        {deleted ? <p className="empty">This night was deleted.</p> : <Problem error={error} />}
      </>
    );
  }
  // The answer can still be that of the night before.
  if (!data || data.data.id !== id) return <Loading />;
  return <Night details={data.data} />;
}

function Night({ details }: { details: NightDetails }) {
  const { day, night, report } = details;
  return (
    <>
      <PageHeader
        title={formatNight(day, night.nap)}
        note={
          <>
            <Link to="/nights">All Nights</Link> · Times In {formatZone(night)}
          </>
        }
      >
        <div className="steps">
          <Step id={details.previous} label="Previous Night">
            <BackIcon />
          </Step>
          <Step id={details.next} label="Next Night">
            <NextIcon />
          </Step>
        </div>
      </PageHeader>
      {report ? (
        <Report details={details} report={report} />
      ) : (
        <p className="empty">
          The phone has not synced the readings of this night yet, so there is no estimate.
        </p>
      )}
      <div className="columns">
        <AlarmOutcome details={details} />
        <Panel title="Rating And Tags">
          <Facts
            facts={[
              ["Rating", night.rating === null ? "None" : `${night.rating} Of 5`],
              ["Tags", night.tags.map((tag) => TAG_LABELS[tag]).join(", ") || "None"],
            ]}
          />
          {night.note && (
            <div className="note">
              <p>{night.note}</p>
              <span>
                <LockIcon /> Private Note
              </span>
            </div>
          )}
        </Panel>
        <Provenance details={details} />
      </div>
    </>
  );
}

function Step(props: { id: string | null; label: string; children: ReactNode }) {
  if (props.id === null) {
    return (
      <span className="square" aria-disabled="true">
        {props.children}
      </span>
    );
  }
  return (
    <Link className="square" to={`/nights/${props.id}`} aria-label={props.label}>
      {props.children}
    </Link>
  );
}

function Report({ details, report }: { details: NightDetails; report: NightReport }) {
  const { night, goalMinutes } = details;
  const { statistics, spans } = report.estimate;
  const time = (atMs: number) => formatTime(night.startedAtMs + atMs, night);
  const first = spans[0];
  const last = spans.at(-1);
  const difference = statistics.asleepSeconds - goalMinutes * 60;
  return (
    <>
      <div className="tiles">
        <Figure
          value={
            first && last
              ? `${time(first.interval.startMs)} To ${time(last.interval.endMs)}`
              : "None"
          }
          name="In Bed"
        />
        <Figure value={formatDuration(statistics.asleepSeconds)} name="Asleep" />
        <Figure value={orNoData(statistics.efficiency, formatShare)} name="Efficiency" />
        <Figure value={orNoData(statistics.latencySeconds, formatDuration)} name="To Fall Asleep" />
        <Figure
          value={`${statistics.awakenings.length} · ${formatDuration(statistics.awakeSeconds)}`}
          name="Awakenings"
        />
        {!night.nap && (
          <Figure
            value={`${difference < 0 ? "−" : "+"}${formatDuration(difference)}`}
            name={`Against ${formatDuration(goalMinutes * 60)} Goal`}
          />
        )}
      </div>
      <section className="panel deep" aria-label="Graphs">
        <NightCharts details={details} report={report} />
      </section>
      <div className="columns">
        <ScorePanel report={report} />
        <Panel title="Stages" aside="Share Of The Time Asleep, Estimate">
          <StageShares report={report} />
          <p className="hint">
            Estimated from movement. Deep means lying very still for long, and REM is a guess from
            the usual order of stages. Neither is a sleep lab.
          </p>
        </Panel>
        <SoundPanel details={details} report={report} />
      </div>
      <Panel title="Intervals" aside={`Calculation Version ${report.versions.analysis}`}>
        <div className="scroll tall">
          <Table
            label="Intervals"
            columns={["Start", "End", "Length", "State", "From", "Status"]}
            rows={spans.map((span) => ({
              id: String(span.interval.startMs),
              cells: [
                time(span.interval.startMs),
                time(span.interval.endMs),
                formatDuration((span.interval.endMs - span.interval.startMs) / 1000),
                STAGE_LABELS[span.stage],
                ...describeBasis(span),
              ],
            }))}
          />
        </div>
      </Panel>
    </>
  );
}

function describeBasis(span: StageSpan): [from: string, status: string] {
  switch (span.basis) {
    case "movement":
      return ["Movement", `Estimate, ${span.confidence}% Sure`];
    case "event":
      return ["Phone Use", `Estimate, ${span.confidence}% Sure`];
    case "correction":
      return ["You", "Entered Or Corrected"];
    case "nothing":
      return ["Nothing", "Not Counted"];
  }
}

function ScorePanel({ report }: { report: NightReport }) {
  const { score, regularity } = report;
  const reasons = {
    scored: "",
    nap: "Naps get no score, because they have no goal.",
    too_many_gaps: "Too much of this night has no readings for a score.",
    no_sleep: "No sleep was found in this night.",
  };
  return (
    <Panel title="Sleep Score" aside={score.total === null ? "" : `${score.total} Of 100`}>
      {score.total === null ? (
        <p className="hint">{reasons[score.status]}</p>
      ) : (
        <ul className="score">
          {score.parts.map((part) => {
            const { name, value, target } = describePart(part, regularity.pairs);
            return (
              <li key={part.kind}>
                <span>
                  {name} <b>{value}</b>
                </span>
                <span className="soft">{target}</span>
                <meter min={0} max={100} value={part.points ?? 0} aria-label={`${name} Points`}>
                  {part.points ?? 0}
                </meter>
              </li>
            );
          })}
        </ul>
      )}
    </Panel>
  );
}

function describePart(part: ScorePart, pairs: number) {
  const count = (value: number) => String(Math.round(value));
  switch (part.kind) {
    case "duration":
      return {
        name: "Duration",
        value: orNoData(part.value, formatDuration),
        target: `Goal ${formatDuration(part.target)}`,
      };
    case "efficiency":
      return {
        name: "Efficiency",
        value: orNoData(part.value, formatShare),
        target: `Target ${formatShare(part.target)}`,
      };
    case "awakenings":
      return {
        name: "Awakenings",
        value: orNoData(part.value, count),
        target: `Target ${count(part.target)} Or Fewer`,
      };
    case "regularity":
      return {
        name: "Regularity",
        value: part.value === null ? "Not Yet" : `${count(part.value)} Of 100`,
        target:
          part.value === null
            ? `After 5 Nights In A Row, ${pairs} Of 4 Pairs So Far`
            : `Target ${count(part.target)}`,
      };
    case "deep":
      return {
        name: "Deep Sleep, Estimated",
        value: orNoData(part.value, formatShare),
        target: `Target ${formatShare(part.target)}`,
      };
  }
}

function SoundPanel({ details, report }: { details: NightDetails; report: NightReport }) {
  const { night } = details;
  const heard = [
    ...report.sounds.map((sound) => ({
      id: `${sound.kind} ${sound.interval.startMs}`,
      atMs: sound.interval.startMs,
      text: SOUND_LABELS[sound.kind],
      length: formatDuration((sound.interval.endMs - sound.interval.startMs) / 1000),
    })),
    ...report.events.map((event) => ({
      id: `${event.kind} ${event.atMs}`,
      atMs: event.atMs,
      text: EVENT_LABELS[event.kind],
      length: "",
    })),
  ].sort((first, second) => first.atMs - second.atMs);
  return (
    <Panel
      title="Sounds And Events"
      aside={
        report.listenedSeconds === 0
          ? "Microphone Off"
          : `Snoring ${formatDuration(report.snoringSeconds)}`
      }
    >
      {heard.length === 0 ? (
        <p className="hint">Nothing was noted in this night.</p>
      ) : (
        <div className="scroll">
          <Table
            label="Sounds And Events"
            columns={["Time", "What", "Length"]}
            rows={heard.map(({ id, atMs, text, length }) => ({
              id,
              cells: [formatTime(night.startedAtMs + atMs, night), text, length],
            }))}
          />
        </div>
      )}
      {report.sounds.length > 0 && (
        <p className="hint">A partner, a pet or a television sounds the same as you.</p>
      )}
    </Panel>
  );
}

function AlarmOutcome({ details }: { details: NightDetails }) {
  const { night, rings } = details;
  return (
    <Panel title="Alarm">
      {rings.length === 0 && <p className="hint">No alarm rang in this night.</p>}
      {rings.map((details) => (
        <Facts key={details.ring.startedAtMs} facts={describeRing(details, night)} />
      ))}
    </Panel>
  );
}

const CHALLENGES: Record<Alarm["challenge"], string> = {
  arithmetic: "Arithmetic",
  memory: "Memory Game",
  barcode: "Barcode",
};

function describeRing(
  { ring, alarm }: RingDetails,
  night: NightDetails["night"],
): [string, string][] {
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

function Provenance({ details }: { details: NightDetails }) {
  const { night, report } = details;
  const { correction } = night;
  const sources = {
    recorded: "Recorded By The Phone",
    manual: "Entered By Hand",
    phone_use: "Found From Phone Use",
  };
  const time = (atMs: number) => formatTime(night.startedAtMs + atMs, night);
  const moved: [string, number | null][] = [
    ["Into Bed", correction.intoBedMs],
    ["Fell Asleep", correction.fellAsleepMs],
    ["Woke Up", correction.wokeUpMs],
    ["Out Of Bed", correction.outOfBedMs],
  ];
  const changes: [string, string][] = [
    ...moved.flatMap(([name, atMs]): [string, string][] =>
      atMs === null ? [] : [[name, `Set To ${time(atMs)}`]],
    ),
    ...correction.awakeEdits.map(({ awake, interval }): [string, string] => [
      awake ? "Marked Awake" : "Marked Asleep",
      `${time(interval.startMs)} To ${time(interval.endMs)}`,
    ]),
  ];
  return (
    <Panel title="Source And Corrections">
      <Facts
        facts={[
          ["Source", sources[night.source]],
          [
            "No Readings",
            orNoData(report, ({ estimate }) => formatDuration(estimate.statistics.unknownSeconds)),
          ],
          ...changes,
        ]}
      />
      {changes.length === 0 && <p className="hint">You corrected nothing.</p>}
    </Panel>
  );
}
