# Watch

Morpheus for Wear OS measures movement and heart rate on the wrist, starts, pauses and stops a night, and vibrates for alarms. It is optional. Without a watch, or with one that is flat or out of reach, the phone does everything alone.

No real watch has tried it yet. Emulators test the app, the messages and every rule below, but not Bluetooth itself, the sensors of a night, the battery or how strong the vibration feels ([#8](https://github.com/host39/morpheus/issues/8), [#18](https://github.com/host39/morpheus/issues/18)).

## Install

You need Android 9 or later on the phone and Wear OS 3 or later on the watch. The watch has to be paired with the phone, which the app of its maker does.

1. Install the phone app. Each [Android workflow run](https://github.com/host39/morpheus/actions/workflows/android.yml) has both apps in `morpheus-android`.
2. On the watch, open **Settings**, **About** and tap the build number seven times. Then turn on **ADB Debugging** and **Wireless Debugging** under **Developer Options**.
3. With watch and computer in the same Wi-Fi, choose **Pair New Device** there and run the commands with the addresses and the code that the watch shows.

   ```bash
   adb pair 192.0.2.10:37000
   adb connect 192.0.2.10:41000
   adb -s 192.0.2.10:41000 install wear-debug.apk
   ```

4. Turn wireless debugging off again.
5. Open Morpheus on the watch and allow what it asks for.
6. On the phone, open **Settings** in Morpheus, choose your watch and allow it to reach the app.

A newer version installs over the old one with `adb install -r`, as long as both have the same signature. The builds of the workflow have a new one each time, so uninstall the old app first. On the phone that deletes the nights that are not on a server. Update both apps together, because different versions do not talk to each other.

## Without Google Play

| Step | Needs Google or the maker of the watch |
| --- | --- |
| Setting up and pairing the watch | Yes. Wear OS and the app of the maker decide what they need |
| Installing and updating Morpheus | No. An APK file and `adb` are enough |
| Connecting, also again after a lost connection | No. Both apps use Bluetooth directly |
| Tracking, alarms and the tile | No. Tiles are part of Wear OS |
| Permissions for heart rate | No. They belong to Android |

The build fails when a dependency brings Google Play services, Play Core or Firebase into an app.
The Android workflow checks install, launch, reinstall, and an upgrade to a higher version code on an AOSP phone emulator with both Play Store and Play services absent. The two test APKs use the same debug key. The upgrade also checks that a file in the app's private storage survives. Pairing and reconnecting a physical watch are tracked in [#49](https://github.com/host39/morpheus/issues/49).

| Not supported | Why |
| --- | --- |
| Watches without Wear OS, and Wear OS 2 | The app needs Android 11 on the watch |
| A watch paired with an iPhone | There is no Morpheus for iPhone |
| A connection over Wi-Fi or mobile data | Only Bluetooth is used |
| Two watches at once | The phone lets in the one that you chose |

## A Night With Both

- **Start** on either device. The other one follows, unless you turned off **Follow The Phone** on the watch. If both start on their own, it is one night from the earlier start.
- **Pause, resume and stop** count for both. The newer change wins when both were changed apart from each other.
- **Out of reach**, both go on recording. The watch keeps its readings until the phone has stored them, and a repeated batch is stored once.
- **Clocks** may differ. The devices only exchange how much time has passed.
- **Movement** comes from the wrist where the watch measured, and from the phone for the rest. The night says which one it was, and a watch that was taken off leaves a gap.
- **Heart rate** needs a permission on the watch. Without it, the watch still measures movement. For nights that begin on the phone, Android wants the permission for all the time.
- **At 10% battery**, the watch stops measuring heart rate and keeps the rest.
- **Battery use** of the watch is shown with the night.
- **Beat intervals and blood oxygen** are only listed when the watch has a sensor for them. Morpheus does not record them.

## Alarms

The phone owns every alarm ([alarms](alarms.md)). Its settings have three choices for the watch:

| Vibrate For Alarms | Watch | Phone |
| --- | --- | --- |
| Off | Only shows when the next alarm is | Sounds at once |
| With The Phone (default) | Vibrates | Sounds at once |
| Before The Phone | Vibrates | Sounds after one minute |

- **Before The Phone** waits only while the phone knows that the watch vibrates. If the watch does not confirm it within 3 seconds, stops or loses the connection, the phone sounds at once.
- Snoozing and dismissing on the watch follow the same limits as on the phone. A challenge has to be solved on the phone, and the watch says so.
- An answer names the exact ring, snooze and check it belongs to. One that arrives late or twice changes nothing.
- When the phone is out of reach, the watch vibrates by itself at the last time it heard of. It can then stop its own vibration, but not the alarm of the phone.

## Limits

- Starting a night on the watch while the phone app is closed needs Android 12 or later, and the permission to reach the app that the phone asks for.
- The phone app cannot be reached after a force-stop until it is opened again.
- A night goes to the [server](server.md) once the readings of the watch are complete, or a day after its end. What the watch delivers later stays on the phone.
- The heart rate is what the sensor reports. It is a wellness estimate and not a medical measurement.
