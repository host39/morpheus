# Sleep Rules

Morpheus turns a recording into stages, totals and a score. The rules in [`packages/domain`](../packages/domain) have separate versions.

- Analysis version 4
- Movement version 2
- Sound version 1
- Score version 2

Everything here is an estimate for wellness and not a medical result. No constant has been checked against a sleep lab yet. The [replay tool](#comparing-with-a-reference) exists to do that.

## Recording

- A night is a series of 30 second epochs. During the same boot, the phone counts elapsed time on a clock that never jumps. After a reboot, it uses the wall clock to estimate the gap. The recording resumes at or after the end of the last saved epoch and the last pause or resume event. If the wall clock moved backward, the time the phone spent powered off cannot be recovered.
- **Movement** is measured in windows of one second. Each window gives the standard deviation of the three acceleration axes together. Gravity is constant within a second, so it drops out whatever way the phone lies. The epoch keeps the average and the highest window, in m/s².
- An epoch with fewer than 15 usable seconds has unknown movement. It is never stored as zero.
- **Light** is the average in lux weighted by time. The sensor reports changes only, so a reading holds until the next one. A covered sensor is unknown. The phone's light is also unknown when most usable motion windows show it face-down, even if too few windows are available to measure movement for the epoch.
- **Events** are the screen turning on, an unlock, the phone picked up, the charger connected or removed, pause and resume, and a watch taken off or put on.
- **A [watch](watch.md)** measures movement the same way on the wrist, and the heart rate as the average of an epoch in beats per minute. Values below 25 or above 250 are left out. Time without the watch on the wrist is unknown.

## Scaled Movement

The actigraph shows movement from 0 to 1 against the same night. Zero is the level of the 20th percentile (0.06 m/s² at most), which is the noise of the sensor. One is the 98th percentile, and at least 0.05 m/s² above zero, so a night without movement stays flat. The unscaled value is kept.

With a watch, the movement of the wrist counts, and the phone only fills the time without it. Each device has its own scale, because an arm moves more than a mattress.

## Awake or Asleep

1. Scaled movement is averaged per minute, multiplied by 5 and weighted over the four minutes before, the minute itself and the two after (Cole-Kripke: 0.106, 0.054, 0.058, 0.076, 0.230, 0.074, 0.067). A total of 1 or more is awake. The weights were made for wrist sensors, and the factor 5 is our own choice.
2. An unlock, a pick-up, the charger, pause and resume make that minute and the next awake. A lit screen, or a watch taken off or put on, counts only together with movement, because a notification lights the screen too and a loose watch loses the skin for a moment.
3. Webster's rules follow. After 4, 10 or 15 minutes awake, the next 1, 3 or 4 minutes are awake too. Up to 6 minutes of sleep between two awake periods of 10 minutes are awake, and up to 10 minutes between two of 20.
4. Sleep starts with the first 10 minutes asleep in a row.

Analysis version 2 applies each minute's decision only to the 30-second epochs with movement readings. If either half is missing, it stays unknown even during an unlock. A gap breaks continuous stretches of sleep or waking, so sleep onset requires 20 consecutive observed epochs. A watch reading that arrives later can fill the gap when the night is recalculated.

Lying still while awake looks like sleep to every method based on movement, so time asleep is more likely too long than too short.

## Stages

| Stage | Rule | Confidence |
| --- | --- | --- |
| Awake | As above | 90 from an event, 60 from movement |
| Deep | Average movement below 0.04 over the 5 minutes on each side, for 10 minutes or longer. In the second half of the sleep it takes 25 minutes, because deep sleep fades towards the morning | 40 |
| REM | Starts 5 minutes after deep sleep ends and at least 60 minutes after falling asleep, and lasts from 10 up to 35 minutes later in the night | 20 |
| Light | All other sleep | 50 |

A sleep stage shorter than 3 minutes joins the one before it. Confidence is a judgement about the method and not a measured accuracy.

"Deep" means lying very still for long. It is not what a sleep lab calls deep sleep, and its share can be much higher. REM is a guess from the usual order of the stages, because movement cannot show it. It has no influence on the score.

## Smart Wake

An alarm with a smart window may ring before its time. While a night is tracked, the phone looks every 30 seconds whether all of this is true:

- The newest reading is at most 3 minutes old.
- The person has slept in this recording.
- The current stage is not deep.
- Scaled movement reached 0.1 in at least one of the last 10 epochs.

Otherwise the alarm rings at its time, which the phone has scheduled on its own. A movement is a sign of lighter sleep and no proof of it, so the moment is an estimate like the stages. Nobody has measured yet whether it makes waking up easier.

## Corrections

The recording never changes. Corrections are stored beside it and applied to the estimate. Sleep that the user adds has an unknown depth and counts as asleep without a stage. A night entered by hand works the same way with no recording under it, and so does one that the app suggested from phone use.

## Forgotten Nights

When the user allows it, the app looks for a night that was not tracked. It reads when the screen was on during the last 24 hours, and neither which apps were used nor their content.

- The suggestion is the longest time between two uses of the phone. It has at least 3 and at most 16 hours.
- A use of up to 5 minutes with an hour of quiet on both sides counts as awake time within the period.

A phone in another room looks the same as sleep. The app therefore saves nothing until the user accepts, and the night has no stages.

## Sounds

Listening is off until the user turns it on. The microphone is then read in windows of 0.975 seconds. Each one is judged on the phone and replaced by the next. The phone never sends audio and saves none by default.

**Save Sound Clips** is a separate choice in Settings for this library on this phone. A clip can include other people's voices. Tap **Play Clip** under an event to hear the window that first qualified it, the third for snoring, second for talking and first for coughing or loud noise. The phone skips previews during its own playback and while buffered microphone samples drain. The clips have no effect on the report.

The phone keeps up to 20 clips per night and 100 across libraries, removing the oldest when full. Clips become unavailable after 7 days. An offline Android job removes expired files when scheduled, and the app also checks on startup and before use. **Delete All Clips** clears the current library. Turning off clips or listening also clears them. Deleting a night removes its clips.

1. **Level** is the average power in dB below the loudest sound the microphone can report. An epoch keeps the average and the highest window, and is unknown with less than half of its windows. Microphones are not calibrated, so the graph shows dB above the quietest epoch of the same night.
2. **Background** is the level that 80% of the last 5 minutes exceed. A window less than 6 dB above it is not judged, which keeps a fan, rain and silence from using the battery.
3. The [YAMNet](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet) model scores 521 classes. The highest of these that reaches its threshold wins: speech and whispering 0.5, snoring 0.3, coughing and clearing the throat 0.3. Anything else is noise when it is 20 dB above the background.
4. **Events** join windows of the same kind. Snoring may pause for 10 seconds, the others for 5. Snoring needs 3 windows and talking 2.
5. **Snoring time** is the length of the snoring events with the breaths in between, and its share divides by the time the microphone ran.

Time in which the phone itself plays a lullaby or an alarm, or in which another app has the microphone, is unknown. A partner, a pet or a television sounds the same as the user. Sounds do not change the stages. Only estimated snoring can affect the [score](#score).

The model was tried on a few recordings and not on a night:

| Recording | Result |
| --- | --- |
| 2 recordings of snoring | Recognized in both, and the shorter one of 1.5 seconds is too short for an event |
| 3 voices that say or imitate snoring | Talking in 2, nothing in 1 |
| 8 single coughs, most of them acted for games | 3 found |
| 400 single spoken words | 95% found |
| 6 minutes of dishes, a tap, an exercise bike and steady noise | Nothing |
| 1 minute of imitated miaowing | One second taken for snoring, too short for an event |

How often it is wrong in a night at home is not known yet.

## Totals

- **Efficiency** divides time asleep by the time in bed with readings.
- **Awake share** divides time awake by the full time in bed after corrections. In analysis version 4, gaps count only toward the total time in bed. An empty session or one with only gaps has no awake percentage. For example, 2 minutes awake, 14 asleep and 4 unknown give a 10% awake share and 87.5% efficiency.
- The shares of light, deep and REM divide by the time asleep with a known stage.
- An **awakening** is one minute or longer awake between falling asleep and the last sleep.
- A **night belongs to the evening before it**: the day of its start time minus 12 hours. A nap belongs to the day it started.
- **Sleep debt** is the goal times the days with a recording, minus all sleep on those days including naps, and never below zero. Days without a recording are left out.
- **Averages** over a week or more cover nights and leave naps out. Clock times count from noon, so bedtimes before and after midnight average correctly.

## Heart Rate

- The **average** covers all readings while asleep.
- The **lowest** is the lowest average over 5 minutes in a row while asleep, so one bad reading does not count.
- The heart rate changes neither the stages nor the score.

## Regularity

The Sleep Regularity Index compares every minute with the same minute one day later. 100 is the same schedule every day and 0 is no pattern. It looks at the last 14 days and needs 4 pairs of recorded days in a row, for example 5 nights without a break. Days without a recording are unknown. A minute with a gap in either half is left out of the comparison. The middle-of-sleep shift is the average change from one night to the next.

The midpoint is halfway in elapsed time from first falling asleep to final waking. When a night is split across recordings on the same evening, use the earliest sleep onset and latest waking across those recordings. Ignore naps and recordings without sleep. Compare midpoints using the clock at final waking, even when the clocks change during the night.

## Score

| Part | Weight | 100 points | 0 points |
| --- | --- | --- | --- |
| Duration | 35 | The personal goal or more | 40% of the goal or less |
| Efficiency | 20 | 90% | 60% |
| Regularity | 20 | 90 | 40 |
| Awakenings | 15 | 2 or fewer | 10 or more |
| Deep sleep (estimated) | 10 | 15% | 0% |
| Snoring during monitored sleep (estimated) | 5 | 0% | 100% |

Points between the two are linear. Round each part to the nearest point, multiply by its weight, divide the sum by the sum of the included weights and round again. The weights are relative. A part without usable data is left out and shown as such. Naps, nights without sleep and nights with readings for less than 70% of the time get no score.

Version 2 adds an optional snoring estimate. The microphone must have readings for at least 70% of the time asleep after corrections. Count only the portions of [snoring events](#sounds) in those monitored sleep intervals and divide their duration by the monitored sleep time. The Sounds panel still covers the whole recording, including time awake.

For example, 15 minutes of detected snoring in 5 hours of monitored sleep is 5%, worth 95 points for this part. No detected events with enough coverage earns 100 points. Without enough coverage the other parts keep their version 1 result. The weight is small because the microphone cannot tell who made the sound. These endpoints describe a scoring rule and have no medical significance.

## Comparing With a Reference

```bash
cargo run -p morpheus-replay -- night.csv.gz reference.csv
```

The first file comes from the sensor test app. The optional second one is a hypnogram with `start_seconds,end_seconds,stage` on each line, counted from the start of the recording. The report has the series, the analysis, and the accuracy, Cohen's kappa, sensitivity and precision of each stage. Another app is a comparison and not the truth.

### Comparing Stages by Room Sound

To compare one saved recording against the same kind of reference, try the [synthetic example](../packages/replay/tests/fixtures/room.json).

```bash
cargo run -p morpheus-replay -- --recording packages/replay/tests/fixtures/room.json packages/replay/tests/fixtures/reference.csv
```

For your own comparison, supply a local `Recording` JSON object with `source` set to `recorded`, `epochs`, `events` and `sounds`. This is the `readings` object of a plaintext `VersionedRecording`. The command accepts up to 8 MiB after decompression. It cannot open an encrypted account export. Keep the files private. No audio is needed. Sensor Test CSV files contain no sound observations.

The command prints aggregate agreement overall and for three groups of 30-second epochs.

- **Monitored with snoring** has a noise level and overlaps a grouped snoring event for any length of time.
- **Monitored without snoring** has a noise level and no such overlap. Other sounds can occur.
- **Unmonitored** has no usable noise level, even if a sound was detected.

It runs the usual stage estimate once without corrections. Missing movement or reference labels stay out of all comparisons. A reference label of `asleep` counts only for sleep versus wake. Check the sample counts before comparing groups. The microphone cannot tell who made a sound. Differences between groups alone cannot show whether using sound would improve the estimate.

## Sources

- Cole et al., [Automatic sleep/wake identification from wrist activity](https://doi.org/10.1093/sleep/15.5.461), 1992, for the weights and the rescoring. The values were taken from later descriptions, such as [this comparison of scoring methods](https://pmc.ncbi.nlm.nih.gov/articles/PMC8472753/).
- Phillips et al., [Irregular sleep/wake patterns](https://doi.org/10.1038/s41598-017-03171-4), 2017, for the Sleep Regularity Index.
