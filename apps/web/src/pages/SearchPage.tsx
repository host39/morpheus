import { type FormEvent, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { useRequest } from "#web/api/useRequest.ts";
import {
  formatDay,
  formatDuration,
  formatShare,
  formatTime,
  orNoData,
  readTag,
  TAG_LABELS,
} from "#web/format.ts";
import type { NightOverview } from "#web/generated/NightOverview.ts";
import { TagSelect } from "#web/parts/Filters.tsx";
import { SearchIcon } from "#web/parts/icons.tsx";
import { Loading, PageHeader } from "#web/parts/Page.tsx";
import { Problem } from "#web/parts/Problem.tsx";

/** What the server finds at most. */
const MOST_FOUND = 100;

export function SearchPage() {
  const [query, setQuery] = useSearchParams();
  const text = query.get("text") ?? "";
  const tag = readTag(query.get("tag"));
  const [typed, setTyped] = useState(text);
  const active = text.trim() !== "" || tag !== null;
  const search = new URLSearchParams({ text, ...(tag && { tag }) });
  const { data, error, loading } = useRequest<{ items: NightOverview[] }>(
    active ? `/v1/nights/search?${search}` : null,
  );

  const submit = (event: FormEvent) => {
    event.preventDefault();
    setQuery({ ...(typed.trim() && { text: typed.trim() }), ...(tag && { tag }) });
  };

  return (
    <div className="narrow">
      <PageHeader title="Search" />
      <search>
        <form className="search" onSubmit={submit}>
          <SearchIcon />
          <input
            type="search"
            aria-label="Words In A Note"
            placeholder="Words In A Note"
            value={typed}
            onChange={(event) => setTyped(event.target.value)}
          />
          <TagSelect
            tag={tag}
            onChange={(next) => setQuery({ ...(text && { text }), ...(next && { tag: next }) })}
          />
          <button type="submit" className="primary">
            Search
          </button>
        </form>
      </search>
      {!active && <p className="hint">Finds nights by a word in your note or by a tag.</p>}
      {error && <Problem error={error} />}
      {active && loading && !data && <Loading />}
      {active && data && (
        <>
          <p className="hint" role="status">
            {describeCount(data.items.length)}
          </p>
          <ul className="results">
            {data.items.map(({ id, day, night, estimate }) => (
              <li key={id}>
                <Link className="panel" to={`/nights/${id}`}>
                  <b>
                    {formatDay(day)}, {day.slice(0, 4)}
                    {night.nap && " · Nap"}
                  </b>
                  <span className="soft">
                    {formatTime(night.startedAtMs, night)} ·{" "}
                    {orNoData(estimate, ({ statistics }) =>
                      formatDuration(statistics.asleepSeconds),
                    )}{" "}
                    Asleep · {orNoData(estimate?.statistics.efficiency, formatShare)} Efficiency
                  </span>
                  {night.tags.length > 0 && (
                    <span className="tags">
                      {night.tags.map((tag) => (
                        <span key={tag}>{TAG_LABELS[tag]}</span>
                      ))}
                    </span>
                  )}
                  {night.note && <span>{night.note}</span>}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}

function describeCount(count: number): string {
  if (count === 0) return "Nothing found.";
  if (count >= MOST_FOUND) return `The latest ${MOST_FOUND} nights that match.`;
  return count === 1 ? "1 night" : `${count} nights`;
}
