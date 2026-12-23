import { useState } from "react";
import { useRequest } from "#web/api/useRequest.ts";
import { DayChart, type DayValue } from "#web/charts/DayChart.tsx";
import { countDays, fromDayNumber } from "#web/days.ts";
import {
  formatClock,
  formatDate,
  formatDay,
  formatDuration,
  formatRange,
  formatShare,
  NO_DATA,
  orNoData,
  TAG_LABELS,
} from "#web/format.ts";
import type { Trend } from "#web/generated/Trend.ts";
import type { TrendDetails } from "#web/generated/TrendDetails.ts";
import type { TrendPoint } from "#web/generated/TrendPoint.ts";
import { Filters, useFilter } from "#web/parts/Filters.tsx";
import { Loading, PageHeader } from "#web/parts/Page.tsx";
import { Panel } from "#web/parts/Panel.tsx";
import { Problem } from "#web/parts/Problem.tsx";
import { Table } from "#web/parts/Table.tsx";

const CHOICES = [
  { days: 7, name: "Week" },
  { days: 30, name: "Month" },
  { days: 90, name: "3 Months" },
];
/** What the server compares at most. */
const MOST_DAYS = 200;

export function TrendsPage() {
  const { range, tag } = useFilter(30, MOST_DAYS);
  const query = new URLSearchParams({ ...range, ...(tag && { tag }) });
  const { data, error, loading } = useRequest<{ data: TrendDetails }>(`/v1/trends?${query}`);
  return (
    <>
      <PageHeader
        title="Trends"
        note={`${formatRange(range.from, range.to)} · Compared With The ${countDays(range)} Days Before`}
      >
        <Filters choices={CHOICES} most={MOST_DAYS} range={range} tag={tag} />
      </PageHeader>
      {error && <Problem error={error} />}
      {loading && !data && <Loading />}
      {data && (
        <div data-loading={loading}>
          {tag && (
            <p className="hint">
              Only nights with the tag {TAG_LABELS[tag]}. Regularity looks at days in a row and so
              still covers every night.
            </p>
          )}
          {data.data.incompleteNights > 0 && (
            <p className="hint">
              {data.data.incompleteNights === 1
                ? "1 night waits for its readings"
                : `${data.data.incompleteNights} nights wait for their readings`}{" "}
              from the phone, without a part in the averages.
            </p>
          )}
          <Trends details={data.data} />
        </div>
      )}
    </>
  );
}

function Trends({ details }: { details: TrendDetails }) {
  const { report, goalMinutes } = details;
  const { trend, before, regularity, regularityBefore } = report;
  const goal = formatDuration(goalMinutes * 60);

  // A day can have two nights when the user split one.
  const nights = new Map<number, TrendPoint[]>();
  for (const point of report.points.filter(({ nap }) => !nap)) {
    nights.set(point.day, [...(nights.get(point.day) ?? []), point]);
  }
  const byDay = (read: (nights: TrendPoint[]) => number | null): DayValue[] =>
    report.days.map(({ day }) => {
      const found = nights.get(day);
      return { day: fromDayNumber(day), value: found ? read(found) : null };
    });
  const asleep = byDay((found) => found.reduce((sum, { asleepSeconds }) => sum + asleepSeconds, 0));
  const met = asleep.filter(({ value }) => value !== null && value >= goalMinutes * 60).length;

  return (
    <>
      <GoalStrip
        asleep={asleep}
        goalSeconds={goalMinutes * 60}
        title={`${goal} Asleep`}
        note={
          trend.nights === 0
            ? "No Nights In This Period"
            : `Met On ${met} Of ${trend.nights} Nights · Debt ${formatDuration(trend.debtSeconds)}`
        }
      />
      <div className="cards">
        <TrendCard
          title="Time Asleep"
          value={orNoData(trend.asleepSeconds, formatDuration)}
          change={compare(trend.asleepSeconds, before.asleepSeconds, formatDuration, "more")}
          days={asleep}
          show={formatDuration}
          ends={["Shortest", "Longest"]}
        />
        <TrendCard
          title="Bedtime"
          value={orNoData(trend.intoBedMinutes, formatClock)}
          change={compareClock(trend.intoBedMinutes, before.intoBedMinutes)}
          days={byDay((found) => found[0]?.intoBedMinutes ?? null)}
          shape="points"
          show={formatClock}
          ends={["Earliest", "Latest"]}
        />
        <TrendCard
          title="Wake Time"
          value={orNoData(trend.wokeUpMinutes, formatClock)}
          change={compareClock(trend.wokeUpMinutes, before.wokeUpMinutes)}
          days={byDay((found) => found.at(-1)?.wokeUpMinutes ?? null)}
          shape="points"
          show={formatClock}
          ends={["Earliest", "Latest"]}
        />
        <TrendCard
          title="Efficiency"
          value={orNoData(trend.efficiency, formatShare)}
          change={compare(trend.efficiency, before.efficiency, formatPoints, "more")}
          days={byDay((found) => found[0]?.efficiency ?? null)}
          highest={100}
          show={formatShare}
          ends={["Lowest", "Highest"]}
        />
        <TrendCard
          title="Sleep Debt"
          value={trend.nights === 0 ? NO_DATA : formatDuration(trend.debtSeconds)}
          change={
            trend.nights === 0 || before.nights === 0
              ? null
              : compare(trend.debtSeconds, before.debtSeconds, formatDuration, "less")
          }
          days={report.days.map(({ day, debtSeconds }) => ({
            day: fromDayNumber(day),
            value: debtSeconds,
          }))}
          color="awake"
          show={formatDuration}
          note={`Since The First Day, Against ${goal} A Day`}
        />
        <TrendCard
          title="Regularity"
          value={orNoData(regularity.index, (index) => `${Math.round(index)} Of 100`)}
          change={compare(regularity.index, regularityBefore.index, formatPoints, "more")}
          days={report.days.map(({ day, regularity }) => ({
            day: fromDayNumber(day),
            value: regularity,
          }))}
          highest={100}
          show={(index) => `${Math.round(index)} Of 100`}
          note={
            regularity.index === null
              ? `Needs 5 Nights In A Row, ${regularity.pairs} Of 4 Pairs So Far`
              : "Over The 14 Days Up To Each Night"
          }
        />
      </div>
      <Panel title="Weekly Averages" aside="Naps Count Toward The Debt Only">
        <Table
          label="Weekly Averages"
          columns={[
            "Week From",
            "Nights",
            "Asleep",
            "Bedtime",
            "Wake Time",
            "Efficiency",
            "Debt",
            "Regularity",
          ]}
          rows={report.weeks.map(({ firstDay, trend, regularity }) => ({
            id: String(firstDay),
            cells: [
              formatDate(fromDayNumber(firstDay)),
              trend.nights,
              ...describeWeek(trend),
              orNoData(regularity.index, (index) => String(Math.round(index))),
            ],
          }))}
        />
      </Panel>
    </>
  );
}

function describeWeek(trend: Trend): string[] {
  return [
    orNoData(trend.asleepSeconds, formatDuration),
    orNoData(trend.intoBedMinutes, formatClock),
    orNoData(trend.wokeUpMinutes, formatClock),
    orNoData(trend.efficiency, formatShare),
    trend.nights === 0 ? NO_DATA : formatDuration(trend.debtSeconds),
  ];
}

interface Change {
  text: string;
  good: boolean | null;
}

function formatPoints(points: number): string {
  const rounded = Math.round(Math.abs(points));
  return rounded === 1 ? "1 Point" : `${rounded} Points`;
}

function compare(
  now: number | null,
  before: number | null,
  show: (value: number) => string,
  better: "more" | "less",
): Change | null {
  if (now === null || before === null) return null;
  const difference = now - before;
  const text = show(Math.abs(difference));
  if (text === show(0)) return { text: "No Change", good: null };
  return {
    text: `${text} ${difference > 0 ? "More" : "Less"}`,
    good: difference > 0 === (better === "more"),
  };
}

/** Earlier is neither better nor worse. */
function compareClock(now: number | null, before: number | null): Change | null {
  if (now === null || before === null) return null;
  const difference = now - before;
  if (difference === 0) return { text: "No Change", good: null };
  return {
    text: `${formatDuration(difference * 60)} ${difference > 0 ? "Later" : "Earlier"}`,
    good: null,
  };
}

function GoalStrip(props: {
  asleep: DayValue[];
  goalSeconds: number;
  title: string;
  note: string;
}) {
  return (
    <section className="panel deep goal" aria-label="Goal">
      <div>
        <span className="soft">Goal</span>
        <h2>{props.title}</h2>
        <span>{props.note}</span>
      </div>
      <ol className="goal-days">
        {props.asleep.map(({ day, value }) => {
          const state = value === null ? "none" : value >= props.goalSeconds ? "met" : "missed";
          const words = { none: NO_DATA, met: "Goal Met", missed: "Goal Not Met" };
          const label = `${formatDay(day)}, ${words[state]}`;
          return (
            <li key={day} className={state} title={label}>
              <span className="hidden">{label}</span>
            </li>
          );
        })}
      </ol>
      {props.asleep.length > 1 && (
        <p className="goal-range" aria-hidden="true">
          <span>{formatDate(props.asleep[0]?.day ?? "")}</span>
          <span>{formatDate(props.asleep.at(-1)?.day ?? "")}</span>
        </p>
      )}
    </section>
  );
}

function TrendCard(props: {
  title: string;
  value: string;
  change: Change | null;
  days: DayValue[];
  show: (value: number) => string;
  shape?: "bars" | "points";
  color?: "asleep" | "awake";
  highest?: number;
  /** Names of the lowest and the highest value. */
  ends?: [string, string];
  note?: string;
}) {
  const [asTable, setAsTable] = useState(false);
  const { title, change, days, show, ends } = props;
  const known = days.flatMap(({ value }) => (value === null ? [] : [value]));
  const note =
    ends && known.length > 0
      ? `${ends[0]} ${show(Math.min(...known))} · ${ends[1]} ${show(Math.max(...known))}`
      : props.note;
  return (
    <section className="panel deep card" aria-label={title}>
      <header>
        <h2>{title}</h2>
        {change && (
          <span className="aside" data-good={change.good ?? undefined}>
            {change.text}
          </span>
        )}
      </header>
      <b className="headline">{props.value}</b>
      {asTable ? (
        <div className="scroll">
          <Table
            label={title}
            columns={["Day", title]}
            rows={days.map(({ day, value }) => ({
              id: day,
              cells: [formatDay(day), orNoData(value, show)],
            }))}
          />
        </div>
      ) : (
        <DayChart
          label={title}
          days={days}
          shape={props.shape ?? "bars"}
          color={props.color ?? "asleep"}
          highest={props.highest}
          show={show}
        />
      )}
      <footer>
        <span>{note}</span>
        <button type="button" className="link" onClick={() => setAsTable(!asTable)}>
          {asTable ? "Show As Chart" : "Show As Table"}
        </button>
      </footer>
    </section>
  );
}
