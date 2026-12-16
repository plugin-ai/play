# Troubleshooting Log Tags

Use focused logcat filters when a row fails.

## Useful Tags

| Area | Tags |
| --- | --- |
| Core state | `ApiHandler`, `PluginAccessibility`, `MobilerunContentProvider`, `PortalService` |
| Local transport | `SocketServer`, `PortalWSServer`, `LocalDeviceEventRelay`, `EventHub` |
| Screenshot and MediaProjection | `ScreenCaptureActivity`, `ScreenCaptureService`, `MediaProjectionAutoAccept`, `MediaProjScreenshot`, `AutoAcceptGate` |
| Triggers and notifications | `TriggerRuntime`, `TriggerApi`, `TriggerAlarmReceiver`, `TriggerSmsReceiver`, `MobilerunNotificationListener`, `EventHub` |
| Tasks and cloud | `TaskPrompt`, `TaskPromptNotificationActionReceiver` |
| Files, input, updates | `GestureController`, `FileOperations`, `PackageInstallerAutoAccept`, `KeepAliveService`, `UpdateInstallReceiver` |

## Look For

- Request ID without a response.
- Stale `screen_bounds` after rotation.
- Screenshot or state stuck behind MediaProjection.
- Missing notification access for notification trigger rows.
