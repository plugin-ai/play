# Plugin · An open agent harness for Android

Give a model a task by voice or text. Plugin runs the tools on your phone, sends the results back to the model and shows you its answer. Bring your own model key to start without a Plugin account.

**[Download APK](https://plugin.earth/download)** · [Install with ADB](#with-adb) · [Demo videos](#demo-videos) · [Use my own model](#use-my-own-model) · [What changed from upstream](NOTICE.md#what-plugin-adds)

## Install

Use an Android 8+ phone. No root required. Keep Play Protect enabled. If Android or your organization blocks installation, stop.

### On your phone

Visit [plugin.earth/download](https://plugin.earth/download) and tap **Download APK**. Open `Plugin.apk` from Downloads and review the Android prompt. Tap **Install** if Android allows it.

### With ADB

For developers and QA teams, install [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) and put `adb` on your PATH. Enable **USB debugging** in Developer options, connect one phone by USB and authorize your computer.

Run this in macOS Terminal, a Linux shell or Git Bash on Windows.

```sh
curl -fsS https://plugin.earth/install.sh | sh
```

[Review the script](https://plugin.earth/install.sh) before running it. It downloads the signed APK, checks SHA-256, installs with ADB and verifies the installed package. Rerunning skips an identical build. With multiple devices, set `ANDROID_SERIAL` to the target from `adb devices`. In CI, enable `set -o pipefail` in Bash so a failed script download fails the job.

Review any prompts on your phone. The installer does not grant permissions, remove an existing app or change device security settings.

You can now unplug your phone and turn off USB debugging.

### First launch

Open **Plugin**. Sign in or choose **Use my own model**. Try asking for the installed device executor version. Enable Accessibility only when you want Plugin to interact with other apps. Voice requires an arm64 phone.

[Download the APK](https://plugin.earth/download) · [SHA-256](https://github.com/plugin-ai/play/releases/latest/download/Plugin.apk.sha256) · [Verify the signing certificate](CONTRIBUTING.md#verify-a-release) · [Build from source](#build-and-try-android) · [Release history](https://github.com/plugin-ai/play/releases)

## Demo videos

### Blinkit vs Zepto · Find the better price and stop at payment

Plugin checks both apps for the same black Sony SRS-XB100 speaker. Zepto lists it for ₹2,629 and Blinkit for ₹2,990. That’s **₹361 less (12%)** on Zepto.

One tap on **Proceed with Zepto** takes the same agent back to Zepto. It adds one speaker to the cart and stops at **Pay ₹2,642**. You decide whether to pay.

[![Watch Plugin compare the Sony speaker on Blinkit and Zepto, then stop at payment](docs/demos/blinkit-vs-zepto.gif)](https://github.com/plugin-ai/play/raw/refs/heads/main/docs/demos/blinkit-vs-zepto.mp4)

[Download the uncut MP4](https://github.com/plugin-ai/play/raw/refs/heads/main/docs/demos/blinkit-vs-zepto.mp4) · 51 seconds at 2× · 91 seconds from prompt to payment on a Redmi Note 9 Pro · [Recording details](docs/demos/#recording-details)

### 30 km of range left · Find a fast charger, share the stop and start navigation

A Tata Nexon EV driver has **30 km of range left**. From one typed request, Plugin checks Google Maps for a compatible charger. It finds a **60 kW CCS station with 3 of 4 connectors available**, sends the station details and a Maps link over WhatsApp, then starts turn-by-turn directions for the **2 km drive**.

[![Watch Plugin check a fast charger, send the stop on WhatsApp and start Google Maps navigation](docs/demos/nexon-ev.gif)](https://github.com/plugin-ai/play/raw/refs/heads/main/docs/demos/nexon-ev.mp4)

[Download the uncut MP4](https://github.com/plugin-ai/play/raw/refs/heads/main/docs/demos/nexon-ev.mp4) · 53 seconds at 2× · 81 seconds from job creation to navigation on a Redmi Note 9 Pro · [Recording details](docs/demos/#nexon-ev)

### Personal mode · Use your own model and reopen the answer offline

![Personal mode on a Redmi Note 9 Pro. The model called version, the app displayed 0.8.4-local-qa and the saved answer reopened offline.](docs/personal-mode.gif)

[Reproduce this run](CONTRIBUTING.md#verify-bring-your-own-key-on-android) · Animated summary of a real Android 10 test with Ollama Cloud. The prompt is shortened. The test relay allowed only the version lookup and disconnected before Plugin reopened.

## Use my own model

1. Open Plugin. On the signed-out Home or sign-in screen, tap **Use my own model**. You can skip Plugin account creation.
2. Enter your provider’s **HTTPS API base**, **model ID** and **API key**. The provider must support OpenAI-compatible chat completions and function calling. Enter the base through its version path (for example, `https://ollama.com/v1`). Plugin appends `/chat/completions`. Use the exact model ID available to your provider account.
3. Tap **Use this model**. Type “Read the installed device executor version from my phone” and tap **Send**. You can also tap **Dictate**, review the text and send it. The answer should include the version read from your installation.
4. Reopen Plugin to see the saved result. Personal mode keeps the latest task on this phone. Sending another task replaces it. For tasks that navigate other apps, open **Connection and device access** and enable Plugin in Android Accessibility.

## Three things to try

| Ask Plugin | What to check |
| --- | --- |
| “Use the version tool to tell me the installed device executor version.” | Compare the answer with Plugin’s version in Android App info. |
| “Read the phone clock with the time tool and give me the Unix timestamp in milliseconds.” | The answer should be a 13-digit timestamp close to the time you sent the request. |
| “Open Android Settings and tell me the first three options you see.” | Enable Accessibility first. Compare the answer with the visible labels on your phone. |

## What can Plugin see?

- **Accessibility** lets Plugin inspect screen text and controls, tap, scroll and type in other apps. Screen content can include private messages. Start with the version check before granting this access. Revoke it in Android’s Accessibility settings.
- You can type without granting **microphone** access. Dictation can send audio to your Android speech recognition service. Review the transcript before sending.
- **Personal mode** sends your request and tool results, including any returned screen content, to your chosen provider. Its API key and your latest task are encrypted on the phone. A new task replaces the old one. Remove the connection in **Connection and device access** to clear both. Your provider’s retention and billing policies apply.
- **Managed mode** uses a Plugin account. The backend stores conversations and can share your task and device observations with its model. Sign in to continue a conversation across sessions.

## How it works

```mermaid
flowchart LR
    U[Voice or text] --> H[Personal harness on phone]
    H <-->|Request and tool calls| M[Your model provider]
    H <-->|Actions and results| D[Android device tools]
    D <--> A[Apps and system services]
    U --> B[Managed harness on Plugin backend]
    B <--> P[Managed model]
    B <-->|Actions and results| D
```

## Build and try Android

The commands below build the debug APK directly from source. You need:

- JDK 17 (check with `java -version`)
- Android SDK Platform 35 and Build Tools, with `ANDROID_HOME` or
  `ANDROID_SDK_ROOT` configured
- Android SDK Platform-Tools (`adb`)
- Python 3.9 or newer (the build downloads and verifies the pinned English
  speech model and runtime)
- An Android 8 / API 26 or newer device. Use an arm64 device for voice.

On macOS or Linux, install the SDK components with the Android SDK command-line
tools, then confirm the toolchain before building:

```sh
java -version
adb version
sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
adb devices
```

Enable **Developer options → USB debugging** on the phone and accept the RSA
prompt. The device must appear with status `device`, not `unauthorized` or
`offline`. From a clean checkout, clone and build the app:

```sh
git clone https://github.com/plugin-ai/play.git
cd play
./gradlew :app:assembleDebug :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/earth.plugin.android-*.apk
```

The APK is written to `app/build/outputs/apk/debug/`. If the generated filename
differs by version, install the only APK in that directory:

```sh
find app/build/outputs/apk/debug -maxdepth 1 -name '*.apk' -print
adb install -r "$(find app/build/outputs/apk/debug -maxdepth 1 -name '*.apk' -print -quit)"
```

For a release APK, configure the `PLUGIN_KEYSTORE_PATH`,
`PLUGIN_KEYSTORE_PASSWORD`, `PLUGIN_KEYSTORE_KEY_ALIAS`, and
`PLUGIN_KEYSTORE_KEY_PASSWORD` environment variables, then run
`./gradlew :app:assembleRelease`. Do not use a debug APK for distribution.

For personal mode, go straight to **Use my own model** below. For managed mode, open **Plugin**, sign in and follow setup. Enable Plugin in Android Accessibility for device actions. Enable the microphone to dictate, or choose **Use typing**. From **Your agents**, try **“Open Settings and tell me which Android version this phone runs.”** Review the draft and send it. Open the conversation again to read the answer. If Android protects a screen behind the lock, unlock the phone when prompted.

## Choose where the work runs

In managed mode, Plugin handles identity, task planning and conversation storage. You do not need a model API key. The phone executes the authorized device actions. The configured backend and its model can receive the task and the device observations needed to answer it. Consider what an app screen contains before giving a backend access to it.

A builder can point the same client at compatible identity and runtime services at build time. A custom backend has its own Android installation and account session. To exercise the local device API on the default installation without signing into a hosted account, enable the Accessibility service and run

```sh
adb shell content query --uri content://earth.plugin.android/ping
```

See the [backend profile](docs/backend-profile.md), [device API](docs/local-api.md) and [device setup guide](docs/portal-device-controls.md).

## Contribute

The [contributor guide](CONTRIBUTING.md) maps the voice and typed entry points, device dispatcher, tests and release build.

The [license map](LICENSING.md) covers the Android fork and its dependencies. The Android fork is distributed under AGPL-3.0-or-later. See the [license](LICENSE) and [source credits](NOTICE.md).

[Join the Plugin Discord](https://discord.gg/AVxV2QqMx) · [iOS status](ios/README.md)
