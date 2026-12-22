import assert from "node:assert/strict";
import { test } from "node:test";
import { condense, findRuns, listMarks, pickStep, toBlocks } from "#web/charts/spans.ts";
import type { StageSpan } from "#web/generated/StageSpan.ts";

const span = (stage: StageSpan["stage"], startMs: number, endMs: number) =>
  ({ stage, interval: { startMs, endMs } }) as StageSpan;

test("stages of sleep join into one block and a gap stays one", () => {
  const spans = [
    span("awake", 0, 1),
    span("light", 1, 2),
    span("deep", 2, 3),
    span("unknown", 3, 4),
    span("rem", 4, 5),
  ];
  assert.deepEqual(
    toBlocks(spans, true).map(({ state, startMs, endMs }) => [state, startMs, endMs]),
    [
      ["awake", 0, 1],
      ["asleep", 1, 3],
      ["unknown", 3, 4],
      ["asleep", 4, 5],
    ],
  );
  assert.equal(toBlocks(spans, false).length, 5);
});

test("missing readings are left out of an average and break a line", () => {
  assert.deepEqual(condense([1, null, null, null, 3, 5], 3), [1, null, 4]);
  assert.deepEqual(findRuns([null, 1, 2, null, 0]), [
    { start: 1, values: [1, 2] },
    { start: 4, values: [0] },
  ]);
});

test("marks lie on round times and fit", () => {
  assert.equal(pickStep(14 * 60, 8), 120);
  assert.equal(pickStep(14 * 60, 3), 360);
  assert.deepEqual(listMarks(490, 800, 120), [600, 720]);
});
