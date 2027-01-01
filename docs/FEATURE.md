# Morpheus Features

## Scope and Shared Rules

Morpheus records sleep and runs alarms on Android without a server, account, watch or Google Play services. A paired Wear OS watch is optional. A self-hosted instance adds account sync, restore, a read-only browser viewer and authorized assistant access. Android owns recording, corrections and alarm controls. An operator manages the installation and account admission. Sleep stages, score, movement, noise and heart measurements are wellness estimates. Diagnosis and medical detection are outside scope. A gap or unavailable signal is unknown. Times retain the bedroom time zone for reports; offsets within a recording use elapsed time. Analysis, movement, sound and scoring versions identify the applicable reporting rules.

## Feature Index

| ID | Outcome | Status | Applies to |
| --- | --- | --- | --- |
| [F-001](#f-001-record-nights-and-naps) | Record nights and naps | Supported | Android phone |
| [F-002](#f-002-estimate-movement-awakening-and-sleep-stages) | Estimate movement, awakening and sleep stages | Supported | Android reports, synced browser reports and compatible comparison tools |
| [F-003](#f-003-review-and-correct-sleep-timing) | Review and correct sleep timing | Supported | Android record owners |
| [F-004](#f-004-detect-sounds-and-optionally-keep-local-clips) | Detect sounds and optionally keep local clips | Supported | Android users who grant microphone access |
| [F-005](#f-005-inspect-synchronized-graphs-and-trends) | Inspect synchronized graphs and trends | Supported | Android and read-only browser viewer |
| [F-006](#f-006-explain-the-sleep-score) | Explain the sleep score | Supported | Android and browser reports |
| [F-007](#f-007-play-a-lullaby-and-stop-safely) | Play a lullaby and stop safely | Supported | Android phone |
| [F-008](#f-008-schedule-and-ring-independently-of-tracking) | Schedule and ring independently of tracking | Supported | Android phone |
| [F-009](#f-009-wake-during-a-bounded-smart-window) | Wake during a bounded smart window | Supported | Android phone with a tracked night and enabled smart wake |
| [F-010](#f-010-snooze-dismiss-and-answer-an-awake-check) | Snooze, dismiss and answer an awake check | Supported | Android phone, with eligible watch actions |
| [F-011](#f-011-pair-a-watch-and-combine-sensor-readings) | Pair a watch and combine sensor readings | Supported | Android 9+ with one paired Wear OS 3+ watch |
| [F-012](#f-012-make-the-watch-vibrate-for-alarms) | Make the watch vibrate for alarms | Supported | Paired Wear OS watch and Android |
| [F-013](#f-013-connect-sign-in-and-keep-a-local-copy) | Connect, sign in and keep a local copy | Supported | Android users, web readers and operators |
| [F-014](#f-014-exchange-records-and-resolve-revisions) | Exchange records and resolve revisions | Supported | Authorized Android devices and self-hosted server |
| [F-015](#f-015-control-who-can-open-encrypted-account-data) | Control who can open encrypted account data | Supported | Android owners and authorized web readers |
| [F-016](#f-016-read-synchronized-nights-from-the-web) | Read synchronized nights from the web | Supported | Authorized browser account holders |
| [F-017](#f-017-authorize-read-only-assistant-tools) | Authorize read-only assistant tools | Supported | Hosted MCP token users and on-device Copilot users |
| [F-018](#f-018-restore-an-installation-from-backup) | Restore an installation from backup | Supported | Operators |
| [F-019](#f-019-check-recorded-signals-against-a-reference) | Check recorded signals against a reference | Supported | Test-night operators and researchers using local data |
| [F-020](#f-020-add-nightstand-movement-and-breathing) | Add nightstand movement and breathing | Required | Android users on capable devices, subject to the pending approval decision |
| [F-021](#f-021-support-hosted-mcp-oauth-sign-in) | Support hosted MCP OAuth sign-in | Required | Hosted assistant clients that require OAuth |
| [F-022](#f-022-offer-end-to-end-encryption-at-enrollment) | Offer end-to-end encryption at enrollment | Required | Operators and new browser and Android accounts |

## Record and Read Sleep

### F-001 Record nights and naps

**Supported** for Android phone.

Start, pause, resume and stop a night or nap using the low-light screen or ongoing notification. Recording continues with the display off, without watch, microphone or server. Resume from the last saved interval after an interruption. A wearer can enter a manual record if a night was missed or sensors are unavailable.

- A night is a series of 30 second epochs. During the same boot, the phone counts elapsed time on a clock that never jumps. After a reboot, it uses the wall clock to estimate the gap. The recording resumes at or after the end of the last saved epoch and the last pause or resume event. If the wall clock moved backward, the time the phone spent powered off cannot be recovered.
- **Movement** is measured in windows of one second. Each window gives the standard deviation of the three acceleration axes together. Gravity is constant within a second, so it drops out whatever way the phone lies. The epoch keeps the average and the highest window, in m/s².
- An epoch with fewer than 15 usable seconds has unknown movement. It is never stored as zero.
- **Light** is the average in lux weighted by time. The sensor reports changes only, so a reading holds until the next one. A covered sensor is unknown. The phone's light is also unknown when most usable motion windows show it face-down, even if too few windows are available to measure movement for the epoch.
- **Events** are the screen turning on, an unlock, the phone picked up, the charger connected or removed, pause and resume, and a watch taken off or put on.
- **A watch** measures movement the same way on the wrist, and the heart rate as the average of an epoch in beats per minute. Values below 25 or above 250 are left out. Time without the watch on the wrist is unknown.

**Acceptance.** Start a recording just before midnight, turn the screen off, pause from the notification and resume. The saved duration follows elapsed time, and a 30-second epoch with only 14 seconds of usable movement remains unknown.

### F-002 Estimate movement, awakening and sleep stages

**Supported** for Android reports, synced browser reports and compatible comparison tools.

The actigraph shows movement from 0 to 1 against the same night. Zero is the level of the 20th percentile (0.06 m/s² at most), which is the noise of the sensor. One is the 98th percentile, and at least 0.05 m/s² above zero, so a night without movement stays flat. The unscaled value is kept.

With a watch, the movement of the wrist counts, and the phone only fills the time without it. Each device has its own scale, because an arm moves more than a mattress.

1. Scaled movement is averaged per minute, multiplied by 5 and weighted over the four minutes before, the minute itself and the two after (Cole-Kripke: 0.106, 0.054, 0.058, 0.076, 0.230, 0.074, 0.067). A total of 1 or more is awake. The weights were made for wrist sensors, and the factor 5 is our own choice.
2. An unlock, a pick-up, the charger, pause and resume make that minute and the next awake. A lit screen, or a watch taken off or put on, counts only together with movement, because a notification lights the screen too and a loose watch loses the skin for a moment.
3. Webster's rules follow. After 4, 10 or 15 minutes awake, the next 1, 3 or 4 minutes are awake too. Up to 6 minutes of sleep between two awake periods of 10 minutes are awake, and up to 10 minutes between two of 20.
4. Sleep starts with the first 10 minutes asleep in a row.

Analysis version 2 applies each minute's decision only to the 30-second epochs with movement readings. If either half is missing, it stays unknown even during an unlock. A gap breaks continuous stretches of sleep or waking, so sleep onset requires 20 consecutive observed epochs. A watch reading that arrives later can fill the gap when the night is recalculated.

Lying still while awake looks like sleep to every method based on movement, so time asleep is more likely too long than too short.

| Stage | Rule | Confidence |
| --- | --- | --- |
| Awake | As above | 90 from an event, 60 from movement |
| Deep | Average movement below 0.04 over the 5 minutes on each side, for 10 minutes or longer. In the second half of the sleep it takes 25 minutes, because deep sleep fades towards the morning | 40 |
| REM | Starts 5 minutes after deep sleep ends and at least 60 minutes after falling asleep, and lasts from 10 up to 35 minutes later in the night | 20 |
| Light | All other sleep | 50 |

A sleep stage shorter than 3 minutes joins the one before it. Confidence is a judgement about the method and not a measured accuracy.

"Deep" means lying very still for long. It is not what a sleep lab calls deep sleep, and its share can be much higher. REM is a guess from the usual order of the stages, because movement cannot show it. It has no influence on the score.

**Acceptance.** Run an otherwise stationary night with a missing half-minute and an unlock event. The missing epoch stays Unknown and cannot bridge 20 consecutive observed sleep epochs. A subsequent record with enough observed sleep can report the estimated stages with confidence.

### F-003 Review and correct sleep timing

**Supported** for Android record owners.

The morning report and history permit viewing a recording, rating it, adding tags and a note, refining bedtime and sleep periods, and removing the night. A correction stays alongside the original readings. Added sleep has unknown depth and counts as sleep without a stage. Manual entries have no underlying sensor series. Deleting a night removes its recording and clips; accepted deletion syncs to connected copies.

When the user allows it, the app looks for a night that was not tracked. It reads when the screen was on during the last 24 hours, and neither which apps were used nor their content.

- The suggestion is the longest time between two uses of the phone. It has at least 3 and at most 16 hours.
- A use of up to 5 minutes with an hour of quiet on both sides counts as awake time within the period.

A phone in another room looks the same as sleep. The app therefore saves nothing until the user accepts, and the night has no stages.

**Acceptance.** Let the app suggest a night from phone use, decline it, and verify no history is created. Accept a suggestion later and correct a wake interval. Reports show the revised sleep time without assigning Light, Deep or REM to manually added time.

### F-004 Detect sounds and optionally keep local clips

**Supported** for Android users who grant microphone access.

Listening is off until the user turns it on. The microphone is then read in windows of 0.975 seconds. Each one is judged on the phone and replaced by the next. The phone never sends audio and saves none by default.

**Save Sound Clips** is a separate choice in Settings for this library on this phone. A clip can include other people's voices. Tap **Play Clip** under an event to hear the window that first qualified it, the third for snoring, second for talking and first for coughing or loud noise. The phone skips previews during its own playback and while buffered microphone samples drain. The clips have no effect on the report.

The phone keeps up to 20 clips per night and 100 across libraries, removing the oldest when full. Clips become unavailable after 7 days. An offline Android job removes expired files when scheduled, and the app also checks on startup and before use. **Delete All Clips** clears the current library. Turning off clips or listening also clears them. Deleting a night removes its clips.

1. **Level** is the average power in dB below the loudest sound the microphone can report. An epoch keeps the average and the highest window, and is unknown with less than half of its windows. Microphones are not calibrated, so the graph shows dB above the quietest epoch of the same night.
2. **Background** is the level that 80% of the last 5 minutes exceed. A window less than 6 dB above it is not judged, which keeps a fan, rain and silence from using the battery.
3. The YAMNet model scores 521 classes. The highest of these that reaches its threshold wins: speech and whispering 0.5, snoring 0.3, coughing and clearing the throat 0.3. Anything else is noise when it is 20 dB above the background.
4. **Events** join windows of the same kind. Snoring may pause for 10 seconds, the others for 5. Snoring needs 3 windows and talking 2.
5. **Snoring time** is the length of the snoring events with the breaths in between, and its share divides by the time the microphone ran.

Time in which the phone itself plays a lullaby or an alarm, or in which another app has the microphone, is unknown. A partner, a pet or a television sounds the same as the user. Sounds do not change the stages. Only estimated snoring can affect the score.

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

**Acceptance.** Enable listening without clips, record eligible sound and check that events appear with relative levels and no audio file. Enable clips, play one and delete that night. Its clip disappears, and neither sync nor export contains any audio.

### F-005 Inspect synchronized graphs and trends

**Supported** for Android and read-only browser viewer.

View the same night along a shared time axis for the hypnogram, actigraph, light and recorded sound, with estimated phase times and proportions, awakenings and alarm markers where available. Selecting a time shows that point across graphs. Available watch measurements include heart rate. The browser can arrange displayed graphs. Read weekly and longer trends with duration, regularity, efficiency and sleep debt. Nights with missing readings and manual-only nights show the correct basis without filling gaps.

- **Efficiency** and the **awake share** divide by the time in bed that has readings.
- The shares of light, deep and REM divide by the time asleep with a known stage.
- An **awakening** is one minute or longer awake between falling asleep and the last sleep.
- A **night belongs to the evening before it**: the day of its start time minus 12 hours. A nap belongs to the day it started.
- **Sleep debt** is the goal times the days with a recording, minus all sleep on those days including naps, and never below zero. Days without a recording are left out.
- **Averages** over a week or more cover nights and leave naps out. Clock times count from noon, so bedtimes before and after midnight average correctly.

- The **average** covers all readings while asleep.
- The **lowest** is the lowest average over 5 minutes in a row while asleep, so one bad reading does not count.
- The heart rate changes neither the stages nor the score.

The Sleep Regularity Index compares every minute with the same minute one day later. 100 is the same schedule every day and 0 is no pattern. It looks at the last 14 days and needs 4 pairs of recorded days in a row, for example 5 nights without a break. Days without a recording are unknown. A minute with a gap in either half is left out of the comparison. The middle-of-sleep shift is the average change from one night to the next.

The midpoint is halfway in elapsed time from first falling asleep to final waking. When a night is split across recordings on the same evening, use the earliest sleep onset and latest waking across those recordings. Ignore naps and recordings without sleep. Compare midpoints using the clock at final waking, even when the clocks change during the night.

**Acceptance.** Track one night and one nap. Averages over the week omit the nap, while sleep debt accounts for it. Plot an alarm alongside movement and confirm both use the same recording time axis and bedroom time zone.

### F-006 Explain the sleep score

**Supported** for Android and browser reports.

| Part | Weight | 100 points | 0 points |
| --- | --- | --- | --- |
| Duration | 35 | The personal goal or more | 40% of the goal or less |
| Efficiency | 20 | 90% | 60% |
| Regularity | 20 | 90 | 40 |
| Awakenings | 15 | 2 or fewer | 10 or more |
| Deep sleep (estimated) | 10 | 15% | 0% |
| Snoring during monitored sleep (estimated) | 5 | 0% | 100% |

Points between the two are linear. Round each part to the nearest point, multiply by its weight, divide the sum by the sum of the included weights and round again. The weights are relative. A part without usable data is left out and shown as such. Naps, nights without sleep and nights with readings for less than 70% of the time get no score.

Version 2 adds an optional snoring estimate. The microphone must have readings for at least 70% of the time asleep after corrections. Count only the portions of snoring events in those monitored sleep intervals and divide their duration by the monitored sleep time. The Sounds panel still covers the whole recording, including time awake.

For example, 15 minutes of detected snoring in 5 hours of monitored sleep is 5%, worth 95 points for this part. No detected events with enough coverage earns 100 points. Without enough coverage the other parts keep their version 1 result. The weight is small because the microphone cannot tell who made the sound. These endpoints describe a scoring rule and have no medical significance.

**Acceptance.** Supply a night with complete movement and 15 minutes of snoring during five hours of monitored sleep. The report shows a snoring part of 95, its weighting, other available parts and one overall score. A nap or a night below the 70% coverage threshold has no score.

### F-007 Play a lullaby and stop safely

**Supported** for Android phone.

Preview and loop Rain On Leaves, Night Sea, Crickets, Distant Thunder, Brown Noise or a selected local file with or without tracking. Defaults are Rain On Leaves, 40% volume, a 30-minute timer and a three-minute fade. Optional Play Tonight starts with tracking. Optional Stop On Sleep can fade earlier after estimated onset and retains the timer as the maximum. Stop from the screen or ongoing notification even when locked. Pause during a transient audio focus interruption, resume within the remaining timer, and stop on headphone disconnect or at expiry. Alarm playback has priority. A sound stored on the phone stays local.

**Acceptance.** Start a timer, interrupt audio focus temporarily and return before expiry. Playback resumes with the original end time and fades to silence on schedule. Disconnect headphones and verify it stops without playing through the speaker.

## Wake Up

### F-008 Schedule and ring independently of tracking

**Supported** for Android phone.

Create, edit, disable and test single or weekday-repeating alarms, with a label, next time, skip-next, sound, gradual volume and vibration. The default rise lasts 60 seconds and vibration is enabled. The phone schedules using the platform's exact alarm mechanism and can ring before device unlock. Reconcile scheduled state after restart, update and time or time-zone changes. A nonexistent local time rings after the clock change; an ambiguous repeated time rings on its first occurrence. An alarm more than 60 minutes late stays silent. Use the built-in chime when the chosen sound is missing or still locked. Bedtime Check surfaces exact alarm access, notification, full-screen, volume and Do Not Disturb settings. On Android 12 and 12L missing Exact Alarm Access can delay or lose the scheduled delivery. A force-stop prevents ringing until the app is opened.

**Acceptance.** Schedule an alarm offline without tracking, restart the phone and leave it locked. It rings once at its preserved due time using the app chime if chosen audio is unavailable.

### F-009 Wake during a bounded smart window

**Supported** for Android phone with a tracked night and enabled smart wake.

An alarm with a smart window may ring before its time. Smart wake is initially off. Turning it on selects 30 minutes, with choices of 15, 30 or 45 minutes. While a night is tracked, the phone looks every 30 seconds whether all of this is true:

- The newest reading is at most 3 minutes old.
- The person has slept in this recording.
- The current stage is not deep.
- Scaled movement reached 0.1 in at least one of the last 10 epochs.

Otherwise the alarm rings at its time, which the phone has scheduled on its own. A movement is a sign of lighter sleep and no proof of it, so the moment is an estimate like the stages. Nobody has measured yet whether it makes waking up easier.

**Acceptance.** With no recording or a stale reading, an enabled smart window keeps the original scheduled time. With qualifying recent movement and a non-deep stage the phone may ring once early and does not also ring at the original time.

### F-010 Snooze, dismiss and answer an awake check

**Supported** for Android phone, with eligible watch actions.

Allow zero to three snoozes per ring of 5, 9 or 15 minutes each, with two nine-minute snoozes by default. Set the challenge for Snooze, Dismiss, Both or Never. The awake check is initially off; if enabled, set its delay to 3, 5 or 10 minutes and an answer window of 1, 2 or 5 minutes. Restart, backgrounding and volume buttons do not restore used snoozes. An alarm can require three arithmetic problems, a pattern of tiles, or a barcode or QR code. Scanning stores the configured code, not camera images. Arithmetic is an accessible alternative to scanning. Leaving an incomplete challenge keeps the ring active. The emergency stop uses a ten-second countdown. After dismissal an optional awake check can ask again; when unanswered it re-rings at most twice with the same challenge and no snoozes. A completely unanswered ring ends after 60 minutes. Keep wake outcomes and snoozes in the history once a ring ends.

**Acceptance.** Use the last snooze, restart, and verify no snooze is replenished. Dismiss after the challenge and ignore the awake check. It re-rings under the same challenge without a snooze.

## Use a Watch

### F-011 Pair a watch and combine sensor readings

**Supported** for Android 9+ with one paired Wear OS 3+ watch.

Install the matching phone and watch APK versions without Play services, then grant Bluetooth and whichever heart-rate permission is appropriate. An update needs the existing signature; CI debug builds with a different signature require uninstalling the old build, which clears unsynced phone nights. Direct Bluetooth handles ongoing connection and reconnect. Initial device pairing can still depend on the watch maker. Start on either device or via Wear OS; Follow The Phone controls automatic following. Concurrent starts merge to the earlier one. Newer pause, resume and stop actions converge. Each side continues while out of range and buffered watch data is acknowledged once stored. Relative elapsed time aligns readings instead of comparing wall clocks. The watch contributes motion and optional heart rate, stops heart rate at 10% battery while retaining motion, and shows battery use. Starting on the watch while the phone app is closed requires Android 12+ and access permission. Send a finished night to the server once watch data is complete, or one day after it ended; later watch readings stay on the phone.

**Acceptance.** Start a session from the watch, disconnect midway, record movement, and reconnect. The original night gains the buffered watch readings once. Denied heart-rate permission still leaves wrist motion.

### F-012 Make the watch vibrate for alarms

**Supported** for Paired Wear OS watch and Android.

Choose Off, With The Phone (default) or Before The Phone. In Before The Phone, the watch starts and the phone waits one minute only while waiting is safe. If the watch does not confirm vibration in three seconds, stops or loses connection, the phone sounds immediately. Watch snooze and dismiss follow the current phone ring's limits; wake challenges remain on the phone. Late and duplicate actions targeting another ring step have no effect. The watch can vibrate at its last known time when disconnected and only stop its own vibration.

**Acceptance.** Choose Before The Phone and disconnect just as the watch would respond. The phone begins without waiting a minute and still requires the configured challenge.

## Sync and Access From Other Devices

### F-013 Connect, sign in and keep a local copy

**Supported** for Android users, web readers and operators.

Connect to the configured HTTPS origin. The first account needs the operator setup token and becomes the admin. Further registration can be Off, Pending or Open; Pending requires administrator approval. The browser offers configured OpenID Connect; the phone uses password sign-in. Android accepts a locally installed certificate authority. Local history joins the first account and later accounts have separate libraries. Only the active account's enabled alarms ring. Review and revoke active sessions individually or all other sessions. The phone retains its local library after sign-out and can export readable records without a server.

**Acceptance.** Connect an Android library with one offline night to the first hosted account and sign in on the web to see it. Sign out on Android and verify the local night can still be read there.

### F-014 Exchange records and resolve revisions

**Supported** for Authorized Android devices and self-hosted server.

Sync a finished night, immutable sensor recording, alarm definitions, completed rings and account settings. An alarm's enabled state stays on each phone. Sync at app open and around every six hours, and shortly after a local change when connected. Upload up to 500 changes and 16 MiB per request, with ten-minute processing and a fresh session check after the full body. Use base revision or null for new, and a null body to delete. Pull pages of up to 100 with cursor and `more`. Store the cursor after applying the whole answer. An identical retry preserves the prior revision. Actual conflicts expose both versions in Settings and wait for the user while other records continue. A night deletion also tombstones its recording and prevents late sensor data reopening it. A mismatched history returns HTTP 409 CURSOR_UNKNOWN; the device clears known cursor/revisions and compares its records again. Limit violations leave only those records waiting. A synced alarm arrives off on a new phone, prompts before following a deletion of an active alarm, and leaves a ringing alarm unchanged until it finishes.

**Acceptance.** Lose the reply to a successful night upload and retry. Exactly one night appears. Delete a synced night on one device and try late sensor upload from another; it is rejected without resurrecting the night.

### F-015 Control who can open encrypted account data

**Supported** for Android owners and authorized web readers.

Every account seals nights, settings and alarms. The default permits the server to open a vault after authorization and give the signed-in device the data key. The device-only mode removes the server copy and rotates keys. Save recovery before using it; password, passphrase and security-key slots are additional methods where supported. An unopened device can keep working locally without exchanging the locked account's records. Switching back gives the server access to the current key. Devices complete resealing old readings after a key change, resuming after an interruption. The server can still see metadata such as kinds, counts and sizes, and previous backups retain earlier protection. Account and username at the configured origin are checked to protect against unexpected vault changes.

**Acceptance.** Switch to Only My Devices, then open the account on a new web browser. It requires an existing method. A hosted assistant request with an old grant is blocked.

### F-016 Read synchronized nights from the web

**Supported** for Authorized browser account holders.

View nights, trends, notes, sync age and signed-in devices. Reports calculate inside the browser with bedroom-local timestamps. The server can provide the key for an account permitting its access, or a user unlocks a device-only account. The wrapped key lasts to sign-out or expiry and opened nights stay in page memory. Export encrypted records one per line, or use the viewer to download readable data after opening the account. Recording, correction, alarm and goal controls stay on Android.

**Acceptance.** Sign in to a second time zone and open a synced night. Its displayed times match the bedroom clock and its reports match Android. A web reader cannot schedule an alarm.

### F-017 Authorize read-only assistant tools

**Supported** for Hosted MCP token users and on-device Copilot users.

From Devices And Access, connect an assistant with a named token, re-enter the password, set 30-day, 90-day or one-year expiry and copy it once. Use a bearer token with `/mcp`. Revoke the grant from Devices And Access; a new password also ends tokens. The server opens one authorized readable account per report and lets a client retry if busy. Tools list nights and naps (up to 31 per page), detail a night, summarize up to 200 days against the prior equal period, or list up to 100 days of alarm outcomes. Units are explicit; unknown is null and missing readings are marked. The tools expose whether a night has a private note, without its content. No writes or account management are exposed. The operator can disable hosted tokens globally. Device-only accounts can use the local Copilot plugin with password sign-in without a second factor, an unlock method and a separate revocable session. A Copilot browser host requires its exact origin in the server CORS allowlist. Data included in a response becomes part of the assistant chat.

**Acceptance.** Request last week's sleep summary with an authorized token, revoke the token and verify a repeat is refused. An authorized Copilot device can still read its own device-only account.

### F-018 Restore an installation from backup

**Supported** for Operators.

Save the database separately from configuration and server access keys. Restore a matching current-format database into a fresh volume with listeners stopped. Renew every account history ID and revoke restored sessions and tokens. Verify accounts, permissions and credentials before reopening. Old signed-in devices must sign in again, and the changed history lets devices compare and upload later nights missing from the restored snapshot.

**Acceptance.** Restore a backup that predates a finished night, revoke restored sessions and sign in again on the original phone. The missing night returns through F-014 and the old session remains rejected.

### F-019 Check recorded signals against a reference

**Supported** for Test-night operators and researchers using local data.

The Sensor Test Android app records a selected test night with screen-off sensor readings, elapsed time, gaps and battery measurements. Export its local compressed CSV. The replay command accepts the CSV and optionally a reference CSV with `start_seconds,end_seconds,stage`. It reports sleep/wake and stage agreement, Cohen's kappa, sensitivity and precision. A local plaintext Recording JSON up to 8 MiB decompressed also supports analysis by monitored snoring, monitored without snoring, and unmonitored intervals. The command works on derived readings and requires no audio. Unknown comparison intervals are excluded; an asleep-only label is used only for sleep-versus-wake agreement.

**Acceptance.** Replay a CSV with midnight crossing, a missing movement interval and an annotated sensor-independent reference. Compare only labeled observed intervals and confirm the gap remains visible in the analysis.

## Approved Follow-up Outcomes

### F-020 Add nightstand movement and breathing

**Required** for Android users on capable devices, subject to the pending approval decision.

If the owner approves shipping after the pending patent review, offer nightstand sensing only after a device capability check. Label the source of a 30-second movement series and show breaths per minute only when the signal is clear. Indicate microphone interruption, headphones, phone movement and signal loss and leave mattress placement available when sensing cannot continue. Use the lowest effective level and keep audio entirely local and in memory. Compare battery and charging behavior and verify an observed minute of breathing against a counted reference and the mattress mode. Breathing remains an estimate.

**Acceptance.** A capability failure shows the reason and leaves ordinary tracking available. With a supported phone, a test night produces aligned movement and breathing curves, with no audio in files or sync.

### F-021 Support hosted MCP OAuth sign-in

**Required** for Hosted assistant clients that require OAuth.

An authorized account owner can grant and revoke explicit read-only access using a supported OAuth client. Retain the bearer flow and its account isolation and tools. A grant for a server-readable account must not reveal another account. Device-only still blocks hosted reads.

**Acceptance.** Grant a client access, read an eligible night, revoke the grant and verify its access ends. Switch the account to device-only and verify hosted OAuth reads are denied.

### F-022 Offer end-to-end encryption at enrollment

**Required** for Operators and new browser and Android accounts.

Use Enable End-to-End Encryption as the setting name. Keep the default off unless an operator selects device-only startup for new accounts. Show the new recovery key and require user confirmation before creating the first vault or saving the first records for a device-only enrollment. Keep the existing behavior consistent through Android and web.

**Acceptance.** Start enrollment on a server configured for device-only startup, leave the recovery confirmation unfinished, and see no first vault or records. Complete confirmation and open an authorized device with the saved method.

## Open Questions

- What phones, Android versions and default phone placement pass real overnight tests, including battery, signal loss and Samsung testing?
- F-005 and F-020 depend on real-world signal validation and a decision on shipping sonar. How do measured breathing or sound cues affect a future stage estimate, if at all?
- F-001, F-004, F-007, F-008 and F-011 require physical nights, watch disconnects, alarm and audio recovery, and diagnostic checks beyond emulator coverage. What are the observed false alarms per complete night?
- F-019 has test infrastructure and synthetic evidence. Which annotated reference data and acceptance values establish meaningful stage accuracy?
