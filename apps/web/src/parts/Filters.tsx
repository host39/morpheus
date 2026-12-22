import { type FormEvent, useState } from "react";
import { useSearchParams } from "react-router";
import { checkRange, countDays, type Range, readRange, today } from "#web/days.ts";
import { formatRange, readTag, TAG_LABELS, TAGS } from "#web/format.ts";
import type { Tag } from "#web/generated/Tag.ts";
import { Dialog } from "#web/parts/Dialog.tsx";

export interface Choice {
  days: number;
  name: string;
}

/** Reads the filter from the address, so that a link or a reload shows the same. */
export function useFilter(usual: number, most: number): { range: Range; tag: Tag | null } {
  const [query] = useSearchParams();
  return { range: readRange(query, usual, most), tag: readTag(query.get("tag")) };
}

/** Ranges that end today, a range of its own, and one tag. */
export function Filters(props: { choices: Choice[]; most: number; range: Range; tag: Tag | null }) {
  const [picking, setPicking] = useState(false);
  const [, setQuery] = useSearchParams();
  const { range, tag, choices, most } = props;
  const custom = !(
    range.to === today() && choices.some((choice) => choice.days === countDays(range))
  );

  const choose = (values: Record<string, string>) => setQuery({ ...values, ...(tag && { tag }) });
  const keepRange = (): Record<string, string> =>
    custom ? { ...range } : { days: String(countDays(range)) };

  return (
    <div className="filters">
      {choices.map((choice) => (
        <button
          key={choice.days}
          type="button"
          className="chip"
          aria-pressed={!custom && countDays(range) === choice.days}
          onClick={() => choose({ days: String(choice.days) })}
        >
          {choice.name}
        </button>
      ))}
      <button type="button" className="chip" aria-pressed={custom} onClick={() => setPicking(true)}>
        {custom ? formatRange(range.from, range.to) : "Custom Range"}
      </button>
      <TagSelect
        tag={tag}
        onChange={(next) => setQuery({ ...keepRange(), ...(next && { tag: next }) })}
      />
      {picking && (
        <RangeDialog
          range={range}
          most={most}
          onPick={(next) => choose({ ...next })}
          onClose={() => setPicking(false)}
        />
      )}
    </div>
  );
}

export function TagSelect(props: { tag: Tag | null; onChange: (tag: Tag | null) => void }) {
  return (
    <select
      className="chip"
      aria-label="Tag"
      data-active={props.tag !== null}
      value={props.tag ?? ""}
      onChange={(event) => props.onChange(readTag(event.target.value))}
    >
      <option value="">All Tags</option>
      {TAGS.map((tag) => (
        <option key={tag} value={tag}>
          {TAG_LABELS[tag]}
        </option>
      ))}
    </select>
  );
}

function RangeDialog(props: {
  range: Range;
  most: number;
  onPick: (range: Range) => void;
  onClose: () => void;
}) {
  const [range, setRange] = useState(props.range);
  const [problem, setProblem] = useState<string | null>(null);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const found = checkRange(range, props.most);
    setProblem(found);
    if (found === null) {
      props.onPick(range);
      props.onClose();
    }
  };

  return (
    <Dialog title="Custom Range" onClose={props.onClose}>
      <form className="fields" onSubmit={submit}>
        <label>
          First Day
          <input
            type="date"
            required
            value={range.from}
            onChange={(event) => setRange({ ...range, from: event.target.value })}
          />
        </label>
        <label>
          Last Day
          <input
            type="date"
            required
            value={range.to}
            onChange={(event) => setRange({ ...range, to: event.target.value })}
          />
        </label>
        {problem && (
          <p className="problem" role="alert">
            {problem}
          </p>
        )}
        <button type="submit" className="primary">
          Show
        </button>
      </form>
    </Dialog>
  );
}
