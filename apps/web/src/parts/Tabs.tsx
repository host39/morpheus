import { type KeyboardEvent, type ReactNode, useId, useState } from "react";

export interface Tab {
  name: string;
  content: ReactNode;
}

/** Shows one of several contents. The arrow keys move between the names. */
export function Tabs({ label, tabs }: { label: string; tabs: Tab[] }) {
  const id = useId();
  const [open, setOpen] = useState(0);

  const move = (event: KeyboardEvent<HTMLDivElement>) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    if (step === undefined) return;
    event.preventDefault();
    const next = (open + step + tabs.length) % tabs.length;
    setOpen(next);
    event.currentTarget.querySelectorAll<HTMLElement>("[role=tab]")[next]?.focus();
  };

  return (
    <div className="tabs">
      <div role="tablist" aria-label={label} tabIndex={-1} onKeyDown={move}>
        {tabs.map(({ name }, position) => (
          <button
            key={name}
            type="button"
            role="tab"
            id={`${id}-${position}`}
            aria-selected={position === open}
            aria-controls={`${id}-panel`}
            tabIndex={position === open ? 0 : -1}
            onClick={() => setOpen(position)}
          >
            {name}
          </button>
        ))}
      </div>
      <div role="tabpanel" id={`${id}-panel`} aria-labelledby={`${id}-${open}`}>
        {tabs[open]?.content}
      </div>
    </div>
  );
}
