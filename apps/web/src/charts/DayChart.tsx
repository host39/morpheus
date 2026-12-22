import { useState } from "react";
import { useWidth } from "#web/charts/useWidth.ts";
import { formatDay, NO_DATA } from "#web/format.ts";

const HEIGHT = 96;

export interface DayValue {
  day: string;
  value: number | null;
}

/**
 * One value per day. Amounts are bars from zero. Clock times have no zero, so they are points
 * between the earliest and the latest, with later further up.
 */
export function DayChart(props: {
  label: string;
  days: DayValue[];
  shape: "bars" | "points";
  color: "asleep" | "awake";
  highest?: number;
  show: (value: number) => string;
}) {
  const { days, shape, show } = props;
  const [area, width] = useWidth<HTMLDivElement>();
  const [picked, setPicked] = useState<number | null>(null);
  const known = days.flatMap(({ value }) => (value === null ? [] : [value]));
  if (known.length === 0) return <p className="hint chart-space">No nights in this period.</p>;

  const lowest = shape === "bars" ? 0 : Math.min(...known) - 15;
  const highest = props.highest ?? Math.max(...known) + (shape === "bars" ? 0 : 15);
  const slot = width / days.length;
  const y = (value: number) =>
    HEIGHT - ((value - lowest) / Math.max(highest - lowest, 1)) * (HEIGHT - 4);
  const at = picked === null ? undefined : days[picked];

  return (
    <div
      className="day-chart"
      ref={area}
      onPointerLeave={() => setPicked(null)}
      onPointerMove={(event) => {
        const box = event.currentTarget.getBoundingClientRect();
        const position = Math.floor(((event.clientX - box.left) / box.width) * days.length);
        setPicked(Math.min(Math.max(position, 0), days.length - 1));
      }}
    >
      <svg width={width} height={HEIGHT} role="img" aria-label={`${props.label} By Day`}>
        <line className="base" x1={0} x2={width} y1={HEIGHT} y2={HEIGHT} />
        {picked !== null && (
          <rect className="picked" x={picked * slot} y={0} width={slot} height={HEIGHT} />
        )}
        {days.map(({ day, value }, position) => {
          const x = position * slot;
          const barWidth = Math.max(1, Math.min(slot - 2, 40));
          if (value === null) {
            return (
              <line
                key={day}
                className="none"
                x1={x + slot * 0.2}
                x2={x + slot * 0.8}
                y1={HEIGHT - 2}
                y2={HEIGHT - 2}
              />
            );
          }
          return shape === "bars" ? (
            <rect
              key={day}
              className={`${props.color} fill`}
              x={x + (slot - barWidth) / 2}
              y={y(value)}
              width={barWidth}
              height={HEIGHT - y(value)}
              rx={Math.min(3, slot / 4)}
            />
          ) : (
            <circle
              key={day}
              className={`${props.color} fill`}
              cx={x + slot / 2}
              cy={y(value)}
              r={Math.max(2, Math.min(4.5, slot / 3))}
            />
          );
        })}
      </svg>
      {at && (
        <span
          className="tip"
          style={{ left: `${Math.min(Math.max(((picked ?? 0) + 0.5) * slot, 60), width - 60)}px` }}
        >
          {formatDay(at.day)} · <b>{at.value === null ? NO_DATA : show(at.value)}</b>
        </span>
      )}
    </div>
  );
}
