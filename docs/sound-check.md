# Sound detection on labelled clips

Morpheus reported a cough in **3 of 40 clips (7.5%)** whose main sound was something else. All three were labelled sneezing. Each produced one coughing event. There were no snoring or talking events in this sample.

| Main sound | Clips | Seconds tested | Snoring events | Coughing events | Talking events |
| --- | ---: | ---: | ---: | ---: | ---: |
| Ticking clocks | 10 | 48.750 | 0 | 0 | 0 |
| Dogs | 10 | 44.850 | 0 | 0 | 0 |
| Rain | 10 | 48.750 | 0 | 0 | 0 |
| Sneezing | 10 | 34.125 | 0 | 3 | 0 |
| **Total** | **40** | **176.475** | **0** | **3** | **0** |

The clips with a cough detection were `1-54505-A-21.wav`, `4-156843-A-21.wav` and `5-202220-A-21.wav`. These are **possible false alarms**. The labels identify the main sound and can miss other sounds in the recording. The count excludes general noise, since any of the four sounds can be loud.

## Limits

Each five-second clip starts with an empty sound history. That keeps events from joining across unrelated recordings. It also means the background filter never reaches its 30-window warm-up. Only 36 clips had the three usable windows needed for a snoring event. For talking, 39 had the two windows needed.

This small, balanced selection gives no estimate of false alarms per night or how often a real snore, cough or conversation is missed. A nightly rate needs uninterrupted recordings with event times and known periods of microphone coverage. The check runs on a computer. It does not measure phone microphone behavior or battery use.

## Repeat the check

From the repository root with Rust and [uv](https://docs.astral.sh/uv/) installed, run

```sh
uv run --python 3.12 scripts/check-sounds.py > results.csv
```

The [script](../scripts/check-sounds.py) downloads only the selected WAVs, checks each SHA-256 and prints one row per clip with the tested duration in milliseconds and event counts. To use local copies of the original WAVs, add `--clips /path/to/audio` before the redirection. The audio stays out of the app, the repository and the regular test suite.

1. Resample mono PCM from 44.1 kHz to 16 kHz and round to signed 16-bit samples. Follow the [phone reader](../apps/android/recorder/src/main/kotlin/com/host39/morpheus/recorder/SoundReader.kt) in taking complete 15,600-sample windows. Skip all-zero buffers without closing the gaps in time. Of 200 seconds, the last 125 ms of each clip and 19 all-zero windows were omitted. That left 181 windows of 975 ms.
2. Remove each window's mean, measure its level and scale its peak to 0.5 as in [SoundModel](../apps/android/app/src/main/kotlin/com/host39/morpheus/recording/SoundModel.kt). Run the Android app's bundled YAMNet with LiteRT 2.2.0 on the CPU. The run above used Linux x86-64 and model SHA-256 `4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf`.
3. Send the 521 scores and original level for each window to the [replay example](../packages/replay/examples/sound_clips.rs). It uses the same Rust `Recorder` and `summarize_sounds` as the phone. Count the resulting [sound events](sleep-rules.md#sounds) under sound version 1. Count each clip with at least one unexpected event once in the percentage.

## Sources and permission

Karol J. Piczak's [ESC-10 subset](https://github.com/karolpiczak/ESC-50/blob/33c8ce9eb2cf0b1c2f8bcf322eb349b6be34dbb6/LICENSE#L6-L13) is available under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). The larger ESC-50 dataset has a separate noncommercial license. The [manifest](../scripts/sound-clips.csv) credits each Freesound creator and gives the original title, source link, clip label and digest. All 40 source recordings are listed as CC0. Resampling and scaling happen only during evaluation.

For each of the four labels in each of the five folds, take the first two distinct CC0 sources in [metadata order](https://github.com/karolpiczak/ESC-50/blob/33c8ce9eb2cf0b1c2f8bcf322eb349b6be34dbb6/meta/esc50.csv) with `esc10=True`. This includes everyday background sounds, a pet and a sound easily confused with coughing. No clip was selected by its model output.
