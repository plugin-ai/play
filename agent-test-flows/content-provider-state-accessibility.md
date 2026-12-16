# Content Provider, State, And Accessibility

Use this runbook to verify the content provider and accessibility state exposed by the portal.

## What To Test

- `ping`, `version`, `phone_state`, and `packages`.
- `state` and `state_full` with filtered and unfiltered trees.
- `a11y_tree` and `a11y_tree_full` with filtered and unfiltered trees.
- Clipboard set and get through the provider.
- Overlay visibility and overlay offset.
- Screen keep-awake status and toggle.
- Socket, WebSocket, no-a11y, and trigger provider endpoints.
- Plugin job endpoints `cloud/status` and `cloud/tasks/launch` using the [signed-in task check](task-start-and-cloud.md).

## Orientation Check

Run the state checks in portrait and landscape.

Record:

- Display size from Android.
- Portal `screen_bounds`.
- Filtered node count.
- Unfiltered node count.
- Max `right` and `bottom` bounds.
- Foreground package and activity.

## Evidence To Collect

- Raw provider responses.
- Parsed summary table.
- `dumpsys display` or window display output.
- Logcat only for failing rows.
- For cloud provider rows, record only job state and redacted task IDs.

## Notes

- Do not hardcode expected display sizes.
- The important regression signal is stale bounds or missing visible nodes after rotation.
