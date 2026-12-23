import { TAG_LABELS } from "#web/format.ts";
import type { Tag } from "#web/generated/Tag.ts";

const HIGHEST = 5;

/** How rested the user felt. */
export function Rating({ rating }: { rating: number | null }) {
  if (rating === null) return <p className="hint">Not Rated</p>;
  return (
    <div className="rating">
      <span aria-hidden="true">
        {Array.from({ length: HIGHEST }, (_, position) => (
          // biome-ignore lint/suspicious/noArrayIndexKey: the marks never move
          <i key={position} data-on={position < rating} />
        ))}
      </span>
      {rating} Of {HIGHEST}
    </div>
  );
}

export function Tags({ tags }: { tags: Tag[] }) {
  if (tags.length === 0) return null;
  return (
    <ul className="tags" aria-label="Tags">
      {tags.map((tag) => (
        <li key={tag}>{TAG_LABELS[tag]}</li>
      ))}
    </ul>
  );
}
