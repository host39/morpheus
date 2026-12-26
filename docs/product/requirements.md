# Requirements

Each requirement links to the issue that tracks it. "Built" means the behavior is in the repository and tested.

## Sleep Health Comes First

| Requirement | Status |
| --- | --- |
| Android records nights and naps with a phone alone | Built, not yet tried on real phones ([#7](https://github.com/host39/morpheus/issues/7), [#21](https://github.com/host39/morpheus/issues/21)) |
| A paired Wear OS watch adds movement and heart rate, and controls the night | Built ([watch](../watch.md)), not yet tried on a real watch ([#8](https://github.com/host39/morpheus/issues/8)) |
| Show which signals were available, where gaps occurred and which results are estimates. Allow corrections | Built ([sleep rules](../sleep-rules.md)) |
| Stages, hypnogram and score from the phone alone, always marked as estimates | Built ([sleep rules](../sleep-rules.md)) |
| Suggest a night that was not tracked, from screen times only, and save it when the user agrees | Built ([sleep rules](../sleep-rules.md#forgotten-nights)) |
| Noise, snoring, coughing and talking, judged on the phone with optional short clips kept there for up to 7 days | Built ([sleep rules](../sleep-rules.md#sounds)) and [checked on labelled clips](../sound-check.md). False alarms per night remain unmeasured ([#24](https://github.com/host39/morpheus/issues/24)) |
| Breathing from the nightstand | [#23](https://github.com/host39/morpheus/issues/23) |
| Offline lullabies with a gentle stop | Built with sounds that [a script](../../scripts/make-sounds.py) generates, calls and headphones on real phones follow ([#13](https://github.com/host39/morpheus/issues/13)) |
| Nights compared by duration, regularity, efficiency and sleep debt | Built ([sleep rules](../sleep-rules.md)) ([#10](https://github.com/host39/morpheus/issues/10)) |

Results are wellness estimates and not medical advice. Apnea and other medical detection are out of scope.

## Waking Up Reliably

| Requirement | Status |
| --- | --- |
| Android owns alarm scheduling and ringing, even offline or without tracking. Recurring alarms, gradual sound and vibration | Built ([alarms](../alarms.md)), nights on real phones follow ([#14](https://github.com/host39/morpheus/issues/14)) |
| Optional smart wake within a bounded window | Built ([alarms](../alarms.md)) |
| Limit or disable snoozing, and require a game or a physical task | Built with arithmetic, memory and a barcode ([alarms](../alarms.md)), scanning on a real phone follows ([#15](https://github.com/host39/morpheus/issues/15)) |
| A watch vibrates for alarms and answers them, while the phone stays in charge | Built ([watch](../watch.md#alarms)), not yet tried on a real watch ([#18](https://github.com/host39/morpheus/issues/18)) |
| Follow-up check after dismissal, with accessible recovery | Built ([alarms](../alarms.md)) |

## Data and Access

| Requirement | Status |
| --- | --- |
| Two clients: Android with Wear OS support, and a read-only web viewer. Device controls stay on Android | [#10](https://github.com/host39/morpheus/issues/10), [#11](https://github.com/host39/morpheus/issues/11) |
| Records, derived metrics, settings and wake outcomes on the owner's authenticated server | [#5](https://github.com/host39/morpheus/issues/5) |
| Offline changes queue locally | [#6](https://github.com/host39/morpheus/issues/6) |
| Read-only Model Context Protocol access to authorized data | [#12](https://github.com/host39/morpheus/issues/12) |
| Direct installation without a Play Store account, licensing check or Play services | Built and checked in every build ([watch](../watch.md#without-google-play)), installing on real devices follows ([#4](https://github.com/host39/morpheus/issues/4)) |

## Validation

Record a night offline, wake through a challenge, reconnect and compare the same night across Android, web and Model Context Protocol ([#19](https://github.com/host39/morpheus/issues/19)). Verify that the alarm also works when no night is recorded. General reminders, unrelated health domains and additional clients are outside this scope.

## Open Decisions

- Which phones and Android versions are supported, and whether the mattress or the nightstand is the default place for the phone. Real nights decide this ([#21](https://github.com/host39/morpheus/issues/21)).
- How close the stages come to a reference. No annotated night has been compared yet ([#25](https://github.com/host39/morpheus/issues/25)).
- Whether sonar ships, after a patent check ([#23](https://github.com/host39/morpheus/issues/23)).
- What an assistant may read and later change through Model Context Protocol ([#12](https://github.com/host39/morpheus/issues/12)).
