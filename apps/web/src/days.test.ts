import assert from "node:assert/strict";
import { test } from "node:test";
import { checkRange, countDays, lastDays, readRange } from "#web/days.ts";

test("a range of days includes both ends and crosses months", () => {
  assert.deepEqual(lastDays(14, "2026-03-05"), { from: "2026-02-20", to: "2026-03-05" });
  assert.equal(countDays({ from: "2026-02-20", to: "2026-03-05" }), 14);
});

test("a range that cannot be shown says why", () => {
  assert.equal(checkRange({ from: "2026-01-01", to: "2026-01-31" }, 31), null);
  assert.equal(checkRange({ from: "2026-01-01", to: "2026-02-01" }, 31), "Pick at most 31 days.");
  assert.equal(
    checkRange({ from: "2026-01-02", to: "2026-01-01" }, 31),
    "The first day comes after the last one.",
  );
  assert.equal(checkRange({ from: "", to: "2026-01-01" }, 31), "Pick both days.");
});

test("an address with a bad range shows the usual one", () => {
  const read = (query: string) => readRange(new URLSearchParams(query), 14, 200);
  assert.deepEqual(read("from=2026-01-01&to=2026-01-03"), { from: "2026-01-01", to: "2026-01-03" });
  assert.equal(countDays(read("days=30")), 30);
  for (const query of ["", "days=0", "days=9999", "days=1.5", "from=2026-13-01&to=2026-01-03"]) {
    assert.equal(countDays(read(query)), 14, query);
  }
});
