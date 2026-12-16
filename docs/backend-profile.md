# Build for a self-hosted backend

The default debug and release builds use the Plugin identity service at `https://api.plugin.earth/v1/b2cuser` and runtime at `https://live.plugin.earth/v1/plugin/runtime`. Their installation ID is `earth.plugin.android`.

## Configure a distribution

Supply both full HTTPS API bases when building. The identity API owns phone login, Google login and account onboarding. The runtime accepts the resulting session and owns conversations, admissions and device commands. Deploy the compatible identity and runtime services and configure them to trust the same session issuer. Use certificates trusted by the phone.

From the Android repository root, substitute your deployment URLs in this example.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest \
  -PpluginIdentityBaseUrl=https://identity.example.org/v1/b2cuser \
  -PpluginRuntimeBaseUrl=https://runtime.example.org/v1/plugin/runtime
```

For repeat builds, place these two Gradle properties in the distribution’s Gradle properties file. A base may contain a port and plain path segments. Credentials, queries, fragments, relative paths and dot segments are rejected. The managed Plugin hosts belong to their built-in profiles. Custom debug and release builds use the configured pair throughout. The fixed `localQa` and `rank1` build types are available when building the built-in profiles.

For a signed release, use the same properties with `:app:assembleRelease`. The signing configuration reads `PLUGIN_KEYSTORE_PATH`, `PLUGIN_KEYSTORE_PASSWORD`, `PLUGIN_KEYSTORE_KEY_ALIAS` and `PLUGIN_KEYSTORE_KEY_PASSWORD`. For existing distributions, provision the Plugin-prefixed secrets with the same signing key and alias before tagging a release. Android uses the signing certificate to recognize an update.

## Install and verify

A custom distribution has its own Android application ID. The suffix is `backend.b` followed by the first 32 hex digits of SHA-256 of the normalized identity base, a newline and the normalized runtime base. Host case, explicit HTTPS port 443 and a trailing slash normalize to the same pair. For the example URLs above the ID is `earth.plugin.android.backend.b0915990ac462dd10421abc516124f5b2`.

```sh
package=earth.plugin.android.backend.b0915990ac462dd10421abc516124f5b2
python3 scripts/check_portal_apk.py app/build/outputs/apk/debug/*.apk \
  --expected-package "$package" --aapt "$ANDROID_HOME/build-tools/35.0.0/aapt"
adb install -r app/build/outputs/apk/debug/*.apk
adb shell pm path "$package"
```

Open the installed app, sign in and enable its accessibility service. Select this installation as assistant for system voice entry. Test the service on a managed device with `adb shell content query --uri "content://$package/ping"`. Submit a benign task, reopen the conversation and check its reply. Updates signed by the same key for the same normalized pair retain the app sandbox. A changed pair gets a separate install, sign-in, device grants, pending jobs and Android Keystore. Work admitted to the original service belongs to its original install.

## Google sign-in

Register the application ID and signing certificate SHA-1 as an Android OAuth client in the Google Cloud project that owns your identity service’s Web OAuth client. Set `-PpluginGoogleServerClientId=<web-client-id>` when building for your own backend. The public Plugin build uses its configured audience. An unconfigured custom build still supports phone sign-in.

The Google button opens the Android Credential Manager account picker. The client sends the returned ID token as JSON to `POST /login/google` on its configured identity base. The identity service verifies the token, resolves the same account as other clients and issues the ordinary Plugin session. Signing out clears that local session. A new process reads the encrypted Plugin session and reloads Home from the runtime.

Run `python3 scripts/test_backend_profile.py`, `python3 scripts/test_google_native_entry.py` and the Android JVM suite. On a signed-in device verify the native chooser, the protected catalog, and a cold reopen with the same account and conversation IDs.
