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

test("a gap inside one group splits the line and keeps isolated zero readings", () => {
  assert.deepEqual(condense([1, 3, null, 0, null, null, 4, 6], 1), [
    [{ start: 0, end: 2, value: 2 }],
    [{ start: 3, end: 4, value: 0 }],
    [{ start: 6, end: 8, value: 5 }],
  ]);
  assert.deepEqual(condense([null, null], 1), []);
});

test("a short last group uses only its own time on the shared axis", () => {
  assert.deepEqual(condense([null, 1, 3, 5, 7], 2), [
    [
      { start: 1, end: 4, value: 3 },
      { start: 4, end: 5, value: 7 },
    ],
  ]);
});

test("missing readings break a line", () => {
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
