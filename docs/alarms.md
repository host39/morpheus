# Alarms

The phone schedules and rings its alarms alone. They need no network, account, watch or running sleep tracking.

## How an Alarm Rings

Android wakes the app through [`setAlarmClock`](https://developer.android.com/reference/android/app/AlarmManager#setAlarmClock(android.app.AlarmManager.AlarmClockInfo,%20android.app.PendingIntent)), the only kind of alarm that rings on time in every battery saving mode. The app asks for one call at a time, for the next moment that matters. Every call, restart, update, and change of the clock or time zone runs the same function, `Alarms.wake`. It reads the stored state, does what is due and plans the next call, so running it twice or late does no harm.

Alarms and rings are stored where Android can read them before the first unlock after a restart. A ring is saved after every step:

| Phase | Until |
| --- | --- |
| Silent | The snooze ends, or the alarm starts |
| Ringing | The user snoozes or dismisses it, or 60 minutes pass without an answer |
| Resting | It is time to ask whether the user is awake |
| Asking | The user answers, or the time for it runs out and the alarm rings again |

The transitions are pure functions in `Ring.kt` and the next time comes from `Alarm.kt`.

## Rules

- Snoozes count for one ring. A restart, leaving the screen or a volume button gives none back.
- The challenge is three arithmetic problems, tiles to tap in the order they lit up, or a barcode or QR code to scan. Whoever cannot scan it solves the problems instead. The code is stored with the alarm, and no camera picture is kept. Leaving it keeps the alarm ringing. The emergency stop works without it after a countdown of 10 seconds.
- An unanswered awake check rings again under the same challenge with no snoozes, at most twice.
- A smart window rings early only during tracking ([rule](sleep-rules.md#smart-wake)). The time of the alarm stays scheduled until the early ring is stored.
- An alarm that is more than 60 minutes late stays silent, for example because the phone was off.
- A time that the clocks skip rings right after the change, and one that happens twice rings the first time.
- A chosen sound that is gone, or still locked after a restart, is replaced with the chime of the app.

## With a Watch

A [watch](watch.md#alarms) can vibrate too, snooze and dismiss. The phone keeps the schedule and sounds by itself whenever it does not know that the watch vibrates.

## Limits

- After a force-stop in the Android settings nothing rings until the app is opened again.
- On Android 12 and 12L, without Exact Alarm Access an alarm can be delayed or missed while Morpheus is closed. The bedtime check opens the Android setting that restores exact alarms.
- The user can turn the volume down, mute alarms with Do Not Disturb or take permissions away. The bedtime check shows these before the night.
- The user can always switch the phone off. The app does not try to prevent it.
