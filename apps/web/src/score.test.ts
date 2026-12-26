import assert from "node:assert/strict";
import { test } from "node:test";
import type { ScorePart } from "#web/generated/ScorePart.ts";
import { describePart } from "#web/score.ts";

const regularity = { index: 92, pairs: 4, midpointShiftSeconds: 2400 };
const describe = (kind: ScorePart["kind"], value: number | null, target: number) =>
  describePart({ kind, value, target, weight: 5, points: 90 }, regularity);

test("score parts show differences in the units of their targets", () => {
  assert.equal(describe("duration", 25_200, 28_080).target, "Goal 7h 48m · 48 Min Below Target");
  assert.equal(
    describe("efficiency", 89.5, 90).target,
    "Target 90% · 0.5 Percentage Points Below Target",
  );
  assert.equal(describe("awakenings", 1, 2).target, "Target 2 Or Fewer · 1 Awakening Below Target");
  assert.equal(describe("deep", 15, 15).target, "Target 15% · At Target");
  assert.equal(
    describe("regularity", 92, 90).target,
    "Target 90 · 2 Points Above Target · Middle Of Sleep Moved 40 Min",
  );
  assert.equal(
    describe("snoring", 0.02, 0).target,
    "Target 0% Of Monitored Sleep · Less Than 0.1 Percentage Point Above Target",
  );
});

test("missing score parts and midpoint shifts have no invented differences", () => {
  assert.equal(describe("deep", null, 15).target, "Target 15%");
  assert.equal(describe("snoring", null, 0).target, "Too Little Microphone Coverage");
  assert.equal(
    describe("regularity", null, 90).target,
    "After 5 Nights In A Row, 4 Of 4 Pairs So Far",
  );
  const part = { kind: "regularity", value: 91, target: 90, weight: 20, points: 100 } as const;
  assert.equal(
    describePart(part, { ...regularity, midpointShiftSeconds: null }).target,
    "Target 90 · 1 Point Above Target",
  );
});
