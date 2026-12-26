"""Compare grouped room detections only where both audio and a review exist."""

import csv
from bisect import bisect_right
from collections import Counter, deque
from operator import itemgetter

KINDS = ("snoring", "coughing", "talking")


def contains(intervals, start, end):
    index = bisect_right(intervals, start, key=itemgetter(0)) - 1
    return index >= 0 and end <= intervals[index][1]


def read_labels(file, duration):
    rows = csv.reader(file, strict=True)
    if next(rows, []) != ["kind", "start_ms", "end_ms"]:
        raise ValueError("Expected kind,start_ms,end_ms")
    groups = {kind: [] for kind in ("reviewed", *KINDS)}
    for kind, start, end in rows:
        start, end = int(start), int(end)
        if kind not in groups or not 0 <= start < end <= duration:
            raise ValueError("Invalid annotation")
        groups[kind].append((start, end))
    for intervals in groups.values():
        intervals.sort()
        for before, after in zip(intervals, intervals[1:]):
            if before[1] > after[0]:
                raise ValueError("Overlapping annotations of the same kind")
    reviewed = []
    for start, end in groups.pop("reviewed"):
        if reviewed and reviewed[-1][1] == start:
            start = reviewed.pop()[0]
        reviewed.append((start, end))
    if not reviewed or any(
        not contains(reviewed, start, end)
        for events in groups.values()
        for start, end in events
    ):
        raise ValueError("Missing review coverage")
    return reviewed, groups


class NightReview:
    def __init__(self, file, duration_ms, window_ms):
        self.reviewed, self.labels = read_labels(file, duration_ms)
        self.duration_ms = duration_ms
        self.window_ms = window_ms
        self.usable_ms = 0
        self.covered = []

    def observe(self, start):
        """One complete nonzero window, in time order."""
        self.usable_ms += self.window_ms
        end = start + self.window_ms
        if contains(self.reviewed, start, end):
            if self.covered and self.covered[-1][1] == start:
                start = self.covered.pop()[0]
            self.covered.append((start, end))

    def compare(self, events):
        # Both sets of intervals are ordered and disjoint within each kind.
        pending = {kind: deque(rows) for kind, rows in self.labels.items()}
        unmatched = Counter()
        matched = Counter()
        excluded = 0
        for event in events:
            kind = event["kind"]
            if kind not in KINDS:
                continue
            interval = event["interval"]
            start, end = interval["startMs"], interval["endMs"]
            if not contains(self.covered, start, end):
                excluded += 1
                continue
            labels = pending[kind]
            while labels and labels[0][1] <= start:
                labels.popleft()
            if labels and labels[0][0] < end:
                labels.popleft()
                matched[kind] += 1
            else:
                unmatched[kind] += 1
        return {
            "duration_ms": self.duration_ms,
            "complete_window_ms": self.duration_ms // self.window_ms * self.window_ms,
            "usable_ms": self.usable_ms,
            "reviewed_usable_ms": sum(end - start for start, end in self.covered),
            "excluded_events": excluded,
            "matched_events": {kind: matched[kind] for kind in KINDS},
            "false_events": {kind: unmatched[kind] for kind in KINDS},
        }


def summarize(nights):
    complete = [
        night for night in nights
        if night["reviewed_usable_ms"] == night["complete_window_ms"] > 0
    ]
    return {
        "nights": nights,
        "complete_nights": len(complete),
        "false_events_per_night": {
            kind: sum(night["false_events"][kind] for night in complete) / len(complete)
            for kind in KINDS
        } if complete else None,
    }
