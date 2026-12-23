import type { ReactNode } from "react";

/** A titled box. `aside` stands at the right of the title. `detailed` puts lines between sections. */
export function Panel(props: {
  title: string;
  aside?: ReactNode;
  detailed?: boolean;
  children: ReactNode;
}) {
  return (
    <section className={props.detailed ? "panel detailed" : "panel"} aria-label={props.title}>
      <header>
        <h2>{props.title}</h2>
        {props.aside && <span className="aside">{props.aside}</span>}
      </header>
      {props.children}
    </section>
  );
}

export function Facts({ facts }: { facts: [name: string, value: ReactNode][] }) {
  return (
    <dl className="facts">
      {facts.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}
