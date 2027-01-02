# Morpheus Architecture

## Phone and watch

Use native Android recording and alarm services with their own lifecycle, permissions and scheduling. The Compose UI controls recording and corrections. Phone sensors and the optional on-device sound model feed timestamped observations into bound Rust analysis rules. Store summarized epochs and versioned analysis inputs, with optional qualifying audio clips kept locally. Keep elapsed time and the bedroom zone. Alarms schedule independently of recording and play locally. A paired Wear OS peer exchanges timestamped movement, heart rate and alarm vibration commands; Android remains the owner of alarm and night records.

## Analysis and synchronization

Keep sleep rules deterministic and free of I/O. Share them between the phone, server and replay tool. Calculate a report from stored epochs and corrections. Version the analysis, movement, sound and score rules so a new interpretation does not silently change the meaning of older observations.

The internal network client authenticates to an optional self-hosted Rust API. Keep recorded data and unsynced operations on the phone during outages. Exchange versioned records and deletions rather than combining guessed current state across devices. A new device uses the same identity and current record keys to restore synchronized history. Preserve locally queued work when a write response is uncertain.

## Server and consumers

Use PostgreSQL for account-scoped records and durable synchronization state. Apply the same domain rules to inputs that the account mode permits the server to read. Distinguish server-authorized and device-only access to sealed data. Keep browser access read-only and limit assistant access by account and grant. Device-only data may be unavailable to server-side reads and assistants. Back up the database together with configuration and required key material. The phone's local-only recordings and sound clips are outside that backup.
