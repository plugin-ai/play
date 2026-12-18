# Plugin Mobile

Give an agent work from your phone. Speak or type a request, follow it in a conversation, and reopen that conversation to read its saved answer. The phone operates apps through its native device controls. In managed mode, the Plugin backend plans the work and keeps your conversations. In personal mode, the phone calls your model provider and saves your latest task locally.

Join the [Plugin Discord community](https://discord.gg/AVxV2QqMx) to share builds, ask questions, and contribute improvements.

| What you want to do | Start here |
| --- | --- |
| Run Plugin on Android with the managed backend | [Build and try Android](#build-and-try-android) |
| Connect the Android client to your own compatible backend | [Configure the two service URLs](docs/backend-profile.md) |
| Run with your own model key, independently of Plugin hosting | [Use my own model](#use-my-own-model) |
| Check iOS availability | [iOS status](ios/README.md). The repository currently ships Android source. |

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

To build without signing in to Plugin, use the personal QA variant instead:

```sh
./gradlew -I app/qa/personal-model.init.gradle \
  -PportalTestBuildType=localQa :app:assembleLocalQa
adb install -r -t app/build/outputs/apk/localQa/*.apk
```

For a release APK, configure the `PLUGIN_KEYSTORE_PATH`,
`PLUGIN_KEYSTORE_PASSWORD`, `PLUGIN_KEYSTORE_KEY_ALIAS`, and
`PLUGIN_KEYSTORE_KEY_PASSWORD` environment variables, then run
`./gradlew :app:assembleRelease`. Do not use a debug APK for distribution.

For personal mode, go straight to **Use my own model** below. For managed mode, open **Plugin**, sign in and follow setup. Enable Plugin in Android Accessibility for device actions. Enable the microphone to dictate, or choose **Use typing**. From **Your agents**, try **“Open Settings and tell me which Android version this phone runs.”** Review the draft and send it. Open the conversation again to read the answer. If Android protects a screen behind the lock, unlock the phone when prompted.

## Use my own model

1. Open Plugin. On the signed-out Home or sign-in screen, tap **Use my own model**. You can skip Plugin account creation.
2. Enter your provider’s **HTTPS API base**, **model ID** and **API key**. The provider must support OpenAI-compatible chat completions and function calling. Enter the base through its version path (for example, `https://ollama.com/v1`). Plugin appends `/chat/completions`. Use the exact model ID available to your provider account.
3. Tap **Use this model**. Type “Read the installed device executor version from my phone” and tap **Send**. You can also tap **Dictate**, review the text and send it. The answer should include the version read from your installation.
4. Reopen Plugin to see the saved result. Personal mode keeps the latest task on this phone. Sending another task replaces it. For tasks that navigate other apps, open **Connection and device access** and enable Plugin in Android Accessibility.

The provider receives your prompt and the device information returned by tools. The provider key is encrypted on this phone. **Connection and device access** lets you change providers or remove the key and clear the task. Plugin sign-in, managed billing and a separate server are unnecessary for personal mode.

## Choose where the work runs

The default build uses Plugin for identity, task planning and conversation storage. You do not need a model API key. The phone executes the authorized device actions. The configured backend and its model can receive the task and the device observations needed to answer it. Consider what an app screen contains before giving a backend access to it.

A builder can point the same client at compatible identity and runtime services at build time. A custom backend has its own Android installation and account session. To exercise the local device API on the default installation without signing into a hosted account, enable the Accessibility service and run

```sh
adb shell content query --uri content://earth.plugin.android/ping
```

See the [backend profile](docs/backend-profile.md), [device API](docs/local-api.md) and [device setup guide](docs/portal-device-controls.md).

## Contribute

The [contributor guide](CONTRIBUTING.md) maps the voice and typed entry points, device dispatcher, tests and release build.

The [license map](LICENSING.md) covers the Android fork and its dependencies. The Android fork is distributed under AGPL-3.0-or-later. See the [license](LICENSE) and [source credits](NOTICE.md).
