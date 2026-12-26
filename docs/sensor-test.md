# Sensor Test Nights

The sensor test app answers what no emulator can: how well a phone records a whole night. [#21](https://github.com/host39/morpheus/issues/21) collects the results, and they decide which phones are supported and where the phone lies by default.

## Before the First Night

1. Install `sensor-test-debug.apk` from the newest [Android workflow run](https://github.com/host39/morpheus/actions/workflows/android.yml).
2. Allow the app to run without a battery limit in Settings, Apps, Sensor Test, Battery. On Samsung phones choose Unrestricted, and check that the app is not in the list of sleeping apps.
3. Run **Test Speaker And Microphone** once at half volume and note which tones were heard.

## Every Night

1. Choose where the phone lies, start the test and lock the phone.
2. In the morning unlock the phone, open the app and press **Stop**.
3. Take a screenshot of the numbers, then press **Save The Readings**. A new test deletes the last one.
4. Write down roughly when you fell asleep and woke up.

| Night | Placement | Keep The Processor Awake | Charger |
| --- | --- | --- | --- |
| 1 | Beside The Pillow | On | Unplugged |
| 2 | Beside The Pillow | Off | Unplugged |
| 3 | Under The Sheet | On | Plugged In |
| 4 | Nightstand | On | Plugged In |

Do this on at least two phone brands, one of them Samsung. Nights 1 and 2 show what keeping the processor awake costs and brings.

## Reading the Result

- **Longest Gap** and **Gaps**: a good night has none over ten seconds.
- **Stopped By The System**: more than zero means that the phone kills apps at night.
- `cargo run -p morpheus-replay -- sensor-test.csv.gz` shows what the sleep rules make of the night.
- Add a reference CSV as the second argument to compare sleep and wake intervals. Write each row as `start_seconds,end_seconds,stage`, aligned to 30-second epochs measured from the start of the recording. Use `awake` or `asleep` if you did not label specific sleep stages.

The `sleep_wake` result shows how much time could be compared on both sides, the sleep time on each side, and the shares of annotated sleep and wake that the estimate matched. It excludes a period if either side is unknown. A synthetic annotation tests how the algorithm handles its inputs. To measure accuracy on real nights, use independent labels, since a motion sensor can confuse quiet wakefulness with sleep.

The readings hold movement, light and phone use, and no sound. Do not attach them to a public issue, because they show when someone slept.

## Not Covered Yet

Sonar range and breathing, whether children or pets hear the tones, and what happens when another app takes the microphone.
