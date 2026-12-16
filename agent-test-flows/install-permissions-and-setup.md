# Install, Permissions, And Setup

Use this runbook before feature-specific checks.

## Discover Target

Record:

- `<adb-serial>` from `adb devices -l`.
- `<api-level>` from `getprop ro.build.version.sdk`.
- Android release.
- `<android-user-id>` from `am get-current-user`.
- Display size and density.

## Install

- Use update install when credentials need to stay in place.
- Use clean install only for baseline comparison or clean onboarding checks.
- Launch `earth.plugin.android/com.mobilerun.portal.ui.MainActivity` after install.

## Enable Services

Enable or verify:

- Accessibility service: `earth.plugin.android/com.mobilerun.portal.service.MobilerunAccessibilityService`.
- Notification listener: `earth.plugin.android/com.mobilerun.portal.service.MobilerunNotificationListener`, when notification tests are in scope.
- Runtime permissions needed for the selected checks.

Once enrolled, qualify the packaged fork and its live executor together:

```sh
python3 scripts/check_portal_apk.py "$PLUGIN_APK" --expected-package "$APP_ID" --serial "$ANDROID_SERIAL" --user "$ANDROID_USER"
```

Use the application ID from the built variant. Source namespaces and service labels can be identical across installations. Check that the current Android user granted the fork and that Android has bound its service. When retiring an earlier test installation, preserve its data and the other enabled accessibility services.

## Orientation

Run state checks in portrait and landscape. Record the Android display size and portal state after each change.

## Cleanup

- Stop streams.
- Disable local socket/WebSocket servers if enabled.
- Leave credentials intact unless this was a clean-install test.
