import { type ReactNode, useEffect } from "react";

/** The title of a page, what it covers, and its filters. */
export function PageHeader(props: { title: string; note?: ReactNode; children?: ReactNode }) {
  useEffect(() => {
    document.title = `${props.title} · Morpheus`;
  }, [props.title]);
  return (
    <header className="page-header">
      <div>
        <h1>{props.title}</h1>
        {props.note && <p>{props.note}</p>}
      </div>
      {props.children}
    </header>
  );
}

export function Loading() {
  return (
    <p className="hint" role="status">
      Loading…
    </p>
  );
}
