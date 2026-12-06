# Joystick telemetry: local-first and user-controlled remote mode

## Product contract

Joystick telemetry is a diagnostics feature, not a prerequisite for joystick input. The default is **Local only**. Remote telemetry must never be enabled implicitly by first launch, account sign-in, app update, crash recovery, or a server response.

The user can explicitly switch between:

- **Local only (default):** collect bounded joystick diagnostics on the device. Nothing is transmitted. The user can export/download a diagnostic bundle manually.
- **Remote telemetry (opt-in):** transmit the minimum sanitized telemetry to a configured, authenticated endpoint only while the switch is on. Show the destination and data categories before the first enable.

The switch must be visible and its current state must be understandable without opening a secondary menu. Turning it off immediately stops new network sends. It must not delete the local diagnostic history.

## Data contract

Allowed telemetry fields:

- event timestamp (UTC), monotonic elapsed time, session identifier generated locally;
- joystick lifecycle event: `DOWN`, `MOVE`, `UP`, `CANCEL`;
- normalized axes in the range [-1, 1], direction sector, dead-zone state;
- input dispatch result: `ACCEPTED`, `REJECTED`, `UNKNOWN`;
- input backend identifier and bounded error category/code;
- remote transport round-trip time, retry count, timeout and reconnect state (only when remote mode is enabled).

Do not collect raw screen frames, screenshots, touch coordinates from the virtual-screen preview, chat text, prompts, API keys, passwords, contact data, or arbitrary logcat. Do not include a stable device identifier. Use a random per-session ID and rotate it between sessions.

## Local storage and download

- Store events in the app-private files area, not external/shared storage.
- Use append-only JSONL or the existing diagnostic archive mechanism.
- Bound both event count and total bytes; rotate old sessions and never let telemetry exhaust device storage.
- Redact and validate every string field; cap field lengths and reject control characters.
- Provide a manual **Download local diagnostic report** action using Android's document picker.
- Export should state the included time range and categories. User confirmation is required before sharing the resulting file.

## Remote transport

- Remote transport is disabled unless the user has explicitly enabled it.
- Do not invent or hard-code a vendor collection endpoint. The destination must be configured and shown to the user.
- Require HTTPS, authenticated transport, bounded request size, bounded retry/backoff, and a short retention policy documented by the endpoint owner.
- Queue only bounded, sanitized events. If the endpoint is unavailable, retain them locally; never block joystick movement waiting for telemetry.
- Turning remote mode off cancels pending uploads and prevents queued events from being sent later unless the user explicitly re-enables it and confirms the queue.
- Provide a **Delete local telemetry** action separately from the remote toggle.

## Diagnostics and failure isolation

Telemetry must be best-effort and isolated from input dispatch. Disk or network errors must not block, delay, duplicate, or change joystick actions. Track telemetry pipeline failures in a separate diagnostic category to avoid recursive logging.

## Acceptance tests

1. Fresh install starts in Local only; no telemetry network request occurs.
2. With Local only selected, joystick events are saved locally and can be downloaded.
3. Enabling remote mode requires explicit user action and displays the destination/data summary.
4. Disabling remote mode stops sends immediately and leaves local records intact.
5. Network outage, slow server, disk full, and malformed endpoint never block joystick input.
6. No screenshots, touch-preview coordinates, prompts, secrets, or stable device identifiers appear in exports or payloads.
7. Event buffers, files, request bodies, retries, and error strings all have strict size/time bounds.
8. Rotation, process death, app update, and crash recovery never silently turn remote mode on.

## Implementation boundary

The current virtual-screen preview forwards generic screen-touch gestures. Those coordinates must **not** be repurposed as joystick telemetry: they can reveal what the user is touching. A dedicated joystick control must emit normalized axis events through a separate interface. The telemetry recorder should subscribe to that joystick interface and to dispatch-result callbacks, while the ordinary preview-touch path remains excluded.
