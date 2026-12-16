# Portal device controls

Plugin is an Android accessibility service that provides real-time visual feedback and data collection for UI elements on the screen. It creates an interactive overlay that highlights clickable, checkable, editable, scrollable, and focusable elements, making it an invaluable tool for UI testing, automation development, and accessibility assessment.

## ✨ Features

- Interactive overlay that highlights clickable, checkable, editable, scrollable, and focusable elements
- Local control APIs (HTTP socket server, WebSocket JSON-RPC, and ContentProvider)
- Authenticated device commands scoped to the admitted Plugin job
- Portal screen capture and local diagnostics
- APK install from URLs (including split APKs) with optional auto-accept
- Notification event streaming with per-event toggles

## 🚀 Usage

### ⚙️ Setup
Install or update Plugin in the Android profile where you will use it. For a connected installation, select the device and user explicitly.

```sh
adb -s "$ANDROID_SERIAL" install --user "$ANDROID_USER" -r "$PLUGIN_APK"
```

On first launch, choose **Open Accessibility** on Home. Enable the service for this installation and return to Plugin. Another copy of Portal can appear in the same list and has its own grant. On a provisioned phone, Home reads any existing grant automatically.

After Google or phone sign-in and any required profile details, Plugin shows the same outstanding setup steps. **Continue for now** returns to the app with your account saved. You can retry from Home, or open **Voice settings → Set up this phone** to revisit a typing-only choice.

Choose **Set up microphone** to dictate or **Use typing** to continue with the keyboard. Home checks the current permissions again after returning from Settings and after an update. You can browse existing conversations during setup. If screen access is revoked, restore it on Home to continue device work in the same job.

For voice with the screen locked, open **Voice settings → Locked-phone voice → Set up assistant**. Select Plugin in Android’s assistant chooser. On older Android versions, select the assistant under Default apps. Voice settings rechecks the active service on return. If you cancel or later choose another assistant, you can retry here. The assistant gesture starts voice capture. Tasks that need a protected app screen can still wait for device access.

Open **Device tools → Settings** for optional features such as the local servers. Android handles permission requests associated with those features when you enable them.

### 🔐 Auth Token (Local APIs)

Plugin generates a local auth token for HTTP and WebSocket access.

- In the app: copy the token from Device tools
- Via ADB:
  ```bash
  adb shell content query --uri content://earth.plugin.android/auth_token
  ```

### 🧩 Local APIs

Plugin exposes three local interfaces:

- HTTP socket server (default port 8080)
- WebSocket server (default port 8081)
- ContentProvider (ADB commands)

While the accessibility service runs an HTTP or WebSocket server, Portal shows a "Portal local server running" notification. To keep the servers reachable in the background, turn on **Unrestricted Battery** in Portal **Settings** → **Permissions**, or over ADB:

```bash
adb shell dumpsys deviceidle whitelist +earth.plugin.android
```

See [Local API](local-api.md) for full details and examples.
See [Deep-link inspection](deep-links.md) to discover manifest declarations or check a URI without opening an app.
See [Triggers and Events](triggers.md) for trigger management methods, event taxonomy, and payload contracts.

### 📡 WebSocket Events

Plugin streams notification events over WebSocket when enabled in Settings.

See the [WebSocket Events documentation](websocket-events.md) for setup, permissions, and event formats.
See [Triggers and Events](triggers.md) for the complete `EventType` and `TriggerSource` contract.

### Plugin jobs on the handset

The APK claims commands for its admitted jobs using the Plugin session and an encrypted per-job credential. Portal executes each granted operation through its Android dispatcher. A completed receipt survives disconnection and can be acknowledged when the app reconnects.

### 📴 Local No-Accessibility Mode

Plugin also has an explicit no-accessibility mode for local HTTP and WebSocket hosting. This starts a foreground `PortalService` to keep the local servers available.

In no-accessibility mode, endpoints that do not need Accessibility can respond, but UI tree extraction, gestures, overlay operations, and screenshots still require the AccessibilityService and will fail normally.

```bash
# In Android Accessibility settings, turn off only Plugin’s service for this test.

# Enable no-accessibility local server mode.
adb shell content insert --uri content://earth.plugin.android/set_no_a11y_mode --bind enabled:b:true

# Enable local HTTP on the default port 8080, or pass a custom port.
adb shell content insert --uri content://earth.plugin.android/toggle_socket_server --bind enabled:b:true
adb shell content insert --uri content://earth.plugin.android/toggle_socket_server --bind enabled:b:true --bind port:i:8080

# Enable local WebSocket on the default port 8081, or pass a custom port.
adb shell content insert --uri content://earth.plugin.android/toggle_websocket_server --bind enabled:b:true
adb shell content insert --uri content://earth.plugin.android/toggle_websocket_server --bind enabled:b:true --bind port:i:8081

# Disable no-accessibility mode and stop the foreground PortalService.
adb shell content insert --uri content://earth.plugin.android/set_no_a11y_mode --bind enabled:b:false
```

### 🧭 Transport Matrix

| Capability | ADB ContentProvider | Local HTTP | Local WebSocket  |
| --- | --- | --- | ---  |
| Tree/state/version/packages | Yes | Yes | Yes  |
| Keyboard/overlay/config actions | Yes | Yes | Yes  |
| Clipboard get/set | Yes | Yes | Yes  |
| Screenshot | No direct endpoint | Yes | Yes  |
| Deep-link discovery / resolution | Query | POST | Yes  |
| SMS (`sms/*`) | Query + `sms/send` insert | POST | Yes  |
| APK install | No | No | Yes  |
| `files/*` | No | Yes on Android 11+ | Yes on Android 11+  |

The Plugin build delivers remote device commands through admitted jobs. Android 8 supports the core device controls. File operations require Android 11 or newer.

### 💻 ADB Commands (ContentProvider)

All commands use the ContentProvider authority `content://earth.plugin.android/`.

#### Query Commands (Reading Data)

```bash
# Test connection (ping)
adb shell content query --uri content://earth.plugin.android/ping

# Get app version
adb shell content query --uri content://earth.plugin.android/version

# Get accessibility tree as JSON (visible elements with overlay indices)
adb shell content query --uri content://earth.plugin.android/a11y_tree

# Get full accessibility tree with ALL properties (complete node info)
adb shell content query --uri content://earth.plugin.android/a11y_tree_full

# Get full tree without filtering small elements (< 1% visibility)
adb shell content query --uri 'content://earth.plugin.android/a11y_tree_full?filter=false'

# Get phone state as JSON (current app, focused element, keyboard visibility)
adb shell content query --uri content://earth.plugin.android/phone_state

# Get combined state (accessibility tree + phone state)
adb shell content query --uri content://earth.plugin.android/state

# Get full combined state (full tree + phone state + device context)
adb shell content query --uri content://earth.plugin.android/state_full

# Get full state without filtering
adb shell content query --uri 'content://earth.plugin.android/state_full?filter=false'

# Get list of installed launchable apps
adb shell content query --uri content://earth.plugin.android/packages

# Get local auth token for HTTP/WS access
adb shell content query --uri content://earth.plugin.android/auth_token

# Get clipboard text (requires Plugin Keyboard to be selected)
adb shell content query --uri content://earth.plugin.android/clipboard/get

# Get keep-screen-awake watchdog status
adb shell content query --uri content://earth.plugin.android/screen_keep_awake_status


```

#### Insert Commands (Actions & Configuration)

```bash
# Keyboard text input (base64 encoded, clears field first by default)
adb shell content insert --uri content://earth.plugin.android/keyboard/input --bind base64_text:s:"SGVsbG8gV29ybGQ="

# Keyboard text input without clearing the field first
adb shell content insert --uri content://earth.plugin.android/keyboard/input --bind base64_text:s:"SGVsbG8=" --bind clear:b:false

# Clear text in focused input field
adb shell content insert --uri content://earth.plugin.android/keyboard/clear

# Send key event via keyboard (e.g., Enter key = 66, Backspace = 67)
adb shell content insert --uri content://earth.plugin.android/keyboard/key --bind key_code:i:66

# Set clipboard text
adb shell content insert --uri content://earth.plugin.android/clipboard/set --bind text:s:"Hello World"
adb shell content insert --uri content://earth.plugin.android/clipboard/set --bind text_base64:s:"SGVsbG8gV29ybGQ="

# Set overlay vertical offset (in pixels)
adb shell content insert --uri content://earth.plugin.android/overlay_offset --bind offset:i:100

# Toggle overlay visibility (show/hide)
adb shell content insert --uri content://earth.plugin.android/overlay_visible --bind visible:b:true
adb shell content insert --uri content://earth.plugin.android/overlay_visible --bind visible:b:false

# Configure REST API socket server port (default: 8080)
adb shell content insert --uri content://earth.plugin.android/socket_port --bind port:i:8090

# Enable/disable local HTTP socket server (default port: 8080)
adb shell content insert --uri content://earth.plugin.android/toggle_socket_server --bind enabled:b:true --bind port:i:8080
adb shell content insert --uri content://earth.plugin.android/toggle_socket_server --bind enabled:b:false

# Enable/disable local WebSocket server (default port: 8081)
adb shell content insert --uri content://earth.plugin.android/toggle_websocket_server --bind enabled:b:true --bind port:i:8081
adb shell content insert --uri content://earth.plugin.android/toggle_websocket_server --bind enabled:b:false

# Enable/disable the SMS gateway (default: off)
adb shell content insert --uri content://earth.plugin.android/sms/gateway --bind enabled:b:true
adb shell content insert --uri content://earth.plugin.android/sms/gateway --bind enabled:b:false

# Enable/disable explicit no-accessibility local server mode
adb shell content insert --uri content://earth.plugin.android/set_no_a11y_mode --bind enabled:b:true
adb shell content insert --uri content://earth.plugin.android/set_no_a11y_mode --bind enabled:b:false

# Enable or disable the keep-screen-awake watchdog
adb shell content insert --uri content://earth.plugin.android/toggle_screen_keep_awake --bind enabled:b:true
adb shell content insert --uri content://earth.plugin.android/toggle_screen_keep_awake --bind enabled:b:false


# Toggle production mode UI
adb shell content insert --uri content://earth.plugin.android/toggle_production_mode --bind enabled:b:true

```

#### Common Key Codes

| Key | Code | Key | Code |
|-----|------|-----|------|
| Enter | 66 | Backspace | 67 |
| Tab | 61 | Escape | 111 |
| Home | 3 | Back | 4 |
| Up | 19 | Down | 20 |
| Left | 21 | Right | 22 |

### 📤 Data Output
Element data is returned in JSON format through the ContentProvider queries. The response includes a status field and the requested data. All responses follow this structure:

```json
{
  "status": "success",
  "result": "..."
}
```

For error responses:
```json
{
  "status": "error",
  "error": "Error message"
}
```

## 🔧 Technical Details
- Minimum Android API level: 26 (Android 8.0) for the core compatibility tier
- File operations (`files/*`) require Android 11 or newer in the current build
- Uses Android Accessibility Service API
- Implements custom drawing overlay using Window Manager
- Supports multi-window environments
- Built with Kotlin
