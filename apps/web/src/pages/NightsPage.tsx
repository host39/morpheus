import { useState } from "react";
import { Link } from "react-router";
import { useRequest } from "#web/api/useRequest.ts";
import { type Axis, findBedMinutes, place, SleepBar, SleepLegend } from "#web/charts/SleepBar.tsx";
import { listMarks, pickStep } from "#web/charts/spans.ts";
import { useWidth } from "#web/charts/useWidth.ts";
import {
  formatClock,
  formatDay,
  formatDuration,
  formatHour,
  formatNight,
  formatRange,
  formatShare,
  formatShortDay,
  formatTime,
  formatZone,
  NO_DATA,
  orNoData,
  TAG_LABELS,
} from "#web/format.ts";
import type { NightOverview } from "#web/generated/NightOverview.ts";
import type { TrendDetails } from "#web/generated/TrendDetails.ts";
import { describeRing, listCorrections, SOURCE_LABELS } from "#web/night.ts";
import { Figure } from "#web/parts/Figure.tsx";
import { type Choice, Filters, useFilter } from "#web/parts/Filters.tsx";
import { Loading, PageHeader } from "#web/parts/Page.tsx";
import { Facts, Panel } from "#web/parts/Panel.tsx";
import { Problem } from "#web/parts/Problem.tsx";
import { Rating, Tags } from "#web/parts/Rating.tsx";
import { Table } from "#web/parts/Table.tsx";

const CHOICES: Choice[] = [
  { days: 14, name: "Last 14 Nights" },
  { days: 30, name: "Last 30 Nights" },
];
/** What the server compares at most. */
const MOST_DAYS = 200;

export function NightsPage() {
  const { range, tag } = useFilter(14, MOST_DAYS);
  const query = new URLSearchParams({ ...range, ...(tag && { tag }) });
  const nights = useRequest<{ items: NightOverview[] }>(
    `/v1/nights?from=${range.from}&to=${range.to}`,
  );
  const trends = useRequest<{ data: TrendDetails }>(`/v1/trends?${query}`);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [asTable, setAsTable] = useState(false);

  const found = (nights.data?.items ?? [])
    .filter(({ night }) => tag === null || night.tags.includes(tag))
    .reverse();
  const rows = found.filter(({ night }) => !night.nap);
  const naps = found.filter(({ night }) => night.nap);
  const selected = found.find(({ id }) => id === selectedId) ?? rows[0] ?? naps[0];
  const zones = new Set(found.map(({ night }) => formatZone(night)));
  const zone = zones.size > 1 ? "Times By The Clock Of Each Night" : `Times In ${[...zones][0]}`;

  return (
    <>
      <PageHeader
        title="Nights"
        note={`${formatRange(range.from, range.to)}${found.length > 0 ? ` · ${zone}` : ""}`}
      >
        <Filters choices={CHOICES} most={MOST_DAYS} range={range} tag={tag} />
      </PageHeader>
      {nights.error && <Problem error={nights.error} />}
      {nights.loading && !nights.data && <Loading />}
      {nights.data && found.length === 0 && (
        <p className="empty">
          No nights in this period{tag && ` with the tag ${TAG_LABELS[tag]}`}. Nights appear here
          once your phone has synced them.
        </p>
      )}
      {selected && (
        <div className="split" data-loading={nights.loading}>
          <section className="panel deep" aria-label="Timeline">
            {asTable ? (
              <NightsTable nights={rows} />
            ) : (
              <Timeline nights={rows} selected={selected} onSelect={setSelectedId} />
            )}
            {naps.length > 0 && (
              <div className="naps">
                <h3>Naps</h3>
                {naps.map((nap) => (
                  <button
                    key={nap.id}
                    type="button"
                    className="plain"
                    aria-pressed={nap.id === selected.id}
                    onClick={() => setSelectedId(nap.id)}
                  >
                    {formatDay(nap.day)} · {formatTime(nap.night.startedAtMs, nap.night)} ·{" "}
                    {orNoData(nap.estimate, ({ statistics }) =>
                      formatDuration(statistics.asleepSeconds),
                    )}{" "}
                    Asleep
                  </button>
                ))}
              </div>
            )}
            <button type="button" className="link" onClick={() => setAsTable(!asTable)}>
              {asTable ? "Show As Timeline" : "Show As Table"}
            </button>
          </section>
          <Selected overview={selected} />
        </div>
      )}
      {trends.error && !nights.error && <Problem error={trends.error} />}
      {found.length > 0 && trends.data && <Averages trends={trends.data.data} />}
    </>
  );
}

function Timeline(props: {
  nights: NightOverview[];
  selected: NightOverview;
  onSelect: (id: string) => void;
}) {
  const beds = props.nights.map(findBedMinutes);
  const axis: Axis = {
    start: Math.floor(Math.min(8 * 60, ...beds.map((bed) => bed.start)) / 60) * 60,
    end: Math.ceil(Math.max(22 * 60, ...beds.map((bed) => bed.end)) / 60) * 60,
  };
  const [clock, width] = useWidth<HTMLSpanElement>();
  const most = Math.max(2, Math.floor(width / 60));
  const marks = listMarks(axis.start, axis.end, pickStep(axis.end - axis.start, Math.min(8, most)));
  return (
    <div className="timeline">
      <div className="timeline-row head" aria-hidden="true">
        <span>Night</span>
        <span className="clock" ref={clock}>
          {marks.map((mark) => (
            <span key={mark} style={place(axis, mark)}>
              {formatHour(mark)}
            </span>
          ))}
        </span>
        <span className="number">Asleep</span>
        <span className="number">Eff.</span>
      </div>
      {props.nights.map((overview) => {
        const { statistics } = overview.estimate ?? {};
        return (
          <button
            key={overview.id}
            type="button"
            className="timeline-row"
            aria-pressed={overview.id === props.selected.id}
            onClick={() => props.onSelect(overview.id)}
          >
            <span>{formatShortDay(overview.day)}</span>
            <SleepBar overview={overview} axis={axis} />
            <span className="number">
              {orNoData(statistics, ({ asleepSeconds }) => formatDuration(asleepSeconds))}
            </span>
            <span className="number soft">{orNoData(statistics?.efficiency, formatShare)}</span>
          </button>
        );
      })}
      <SleepLegend />
    </div>
  );
}

function NightsTable({ nights }: { nights: NightOverview[] }) {
  return (
    <Table
      label="Nights"
      columns={["Night", "In Bed", "Fell Asleep", "Woke Up", "Asleep", "Efficiency", "No Readings"]}
      rows={nights.map(({ id, day, night, estimate }) => {
        const statistics = estimate?.statistics;
        const time = (atMs: number) => formatTime(night.startedAtMs + atMs, night);
        return {
          id,
          cells: [
            <Link key="day" to={`/nights/${id}`}>
              {formatDay(day)}
            </Link>,
            orNoData(statistics, ({ inBedSeconds }) => formatDuration(inBedSeconds)),
            orNoData(statistics?.fellAsleepMs, time),
            orNoData(statistics?.wokeUpMs, time),
            orNoData(statistics, ({ asleepSeconds }) => formatDuration(asleepSeconds)),
            orNoData(statistics?.efficiency, formatShare),
            orNoData(statistics, ({ unknownSeconds }) => formatDuration(unknownSeconds)),
          ],
        };
      })}
    />
  );
}

function Selected({ overview }: { overview: NightOverview }) {
  const { id, day, night, estimate, rings } = overview;
  const statistics = estimate?.statistics;
  return (
    <Panel title={formatNight(day, night.nap)} detailed>
      {statistics ? (
        <div className="figures">
          <Figure
            value={formatDuration(statistics.asleepSeconds)}
            name={`Asleep Of ${formatDuration(statistics.inBedSeconds)} In Bed`}
          />
          <Figure value={orNoData(statistics.efficiency, formatShare)} name="Efficiency" />
          <Figure
            value={orNoData(statistics.latencySeconds, formatDuration)}
            name="To Fall Asleep"
          />
          <Figure
            value={String(statistics.awakenings.length)}
            name={`Awakenings · ${formatDuration(statistics.awakeSeconds)} Awake`}
          />
        </div>
      ) : (
        <p className="hint">The phone has not synced the readings of this night yet.</p>
      )}
      {rings.map((ring) => (
        <section key={ring.startedAtMs}>
          <h3>Wake-Up</h3>
          <Facts facts={describeRing(ring, null, night)} />
        </section>
      ))}
      <section>
        <h3>Source</h3>
        <Facts
          facts={[
            ["Night", SOURCE_LABELS[night.source]],
            ["No Readings", orNoData(statistics, (known) => formatDuration(known.unknownSeconds))],
            ...listCorrections(night),
          ]}
        />
      </section>
      <section>
        <h3>How Rested</h3>
        <Rating rating={night.rating} />
        <Tags tags={night.tags} />
      </section>
      <Link className="primary" to={`/nights/${id}`}>
        Open Night
      </Link>
    </Panel>
  );
}

function Averages({ trends }: { trends: TrendDetails }) {
  const { trend, regularity } = trends.report;
  return (
    <div className="averages">
      <Figure value={orNoData(trend.asleepSeconds, formatDuration)} name="Average Asleep" />
      <Figure
        value={trend.nights === 0 ? NO_DATA : formatDuration(trend.debtSeconds)}
        name={`Sleep Debt Against ${formatDuration(trends.goalMinutes * 60)} Goal`}
      />
      <Figure
        value={orNoData(regularity.index, (index) => `${Math.round(index)} Of 100`)}
        name="Regularity"
      />
      <Figure value={orNoData(trend.intoBedMinutes, formatClock)} name="Average Bedtime" />
    </div>
  );
}
