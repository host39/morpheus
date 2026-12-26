import { formatDuration, formatShare, orNoData } from "#web/format.ts";
import type { Regularity } from "#web/generated/Regularity.ts";
import type { ScorePart } from "#web/generated/ScorePart.ts";

function units(value: number, unit: string): string {
  const rounded = Math.round(value * 10) / 10;
  return rounded === 0 ? `Less Than 0.1 ${unit}` : `${rounded} ${unit}${rounded === 1 ? "" : "s"}`;
}

const percentagePoints = (value: number) => units(value, "Percentage Point");

function describeDifference(
  value: number | null,
  target: number,
  format: (value: number) => string,
): string {
  if (value === null) return "";
  if (value === target) return " · At Target";
  const delta = value - target;
  return ` · ${format(Math.abs(delta))} ${delta < 0 ? "Below" : "Above"} Target`;
}

export function describePart(part: ScorePart, regularity: Regularity) {
  const { pairs, midpointShiftSeconds } = regularity;
  const difference = (format: (value: number) => string) =>
    describeDifference(part.value, part.target, format);
  const count = (value: number) => String(Math.round(value));
  switch (part.kind) {
    case "duration":
      return {
        name: "Duration",
        value: orNoData(part.value, formatDuration),
        target: `Goal ${formatDuration(part.target)}${difference((seconds) => (seconds < 60 ? "Less Than 1 Min" : formatDuration(seconds)))}`,
      };
    case "efficiency":
      return {
        name: "Efficiency",
        value: orNoData(part.value, formatShare),
        target: `Target ${formatShare(part.target)}${difference(percentagePoints)}`,
      };
    case "awakenings":
      return {
        name: "Awakenings",
        value: orNoData(part.value, count),
        target: `Target ${count(part.target)} Or Fewer${difference((value) => units(value, "Awakening"))}`,
      };
    case "regularity":
      return {
        name: "Regularity",
        value: part.value === null ? "Not Yet" : `${count(part.value)} Of 100`,
        target:
          part.value === null
            ? `After 5 Nights In A Row, ${pairs} Of 4 Pairs So Far`
            : `Target ${count(part.target)}${difference((value) => units(value, "Point"))}${
                midpointShiftSeconds === null
                  ? ""
                  : ` · Middle Of Sleep Moved ${formatDuration(midpointShiftSeconds)}`
              }`,
      };
    case "deep":
      return {
        name: "Deep Sleep, Estimated",
        value: orNoData(part.value, formatShare),
        target: `Target ${formatShare(part.target)}${difference(percentagePoints)}`,
      };
    case "snoring":
      return {
        name: "Snoring, Estimated",
        value: orNoData(part.value, (share) =>
          share > 0 && share < 1 ? "<1%" : formatShare(share),
        ),
        target:
          part.value === null
            ? "Too Little Microphone Coverage"
            : `Target ${formatShare(part.target)} Of Monitored Sleep${difference(percentagePoints)}`,
      };
  }
}
