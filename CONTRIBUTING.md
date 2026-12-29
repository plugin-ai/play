# Work on the client

| Change | Start here |
| --- | --- |
| Conversation list, transcript and composer | [PhoneHome](app/src/main/java/earth/plugin/portal/ui/PhoneHome.kt), [home layout tests](scripts/test_phone_home_layout.py) |
| Device action handling and upstream parity | [Portal dispatcher](app/src/main/java/earth/plugin/portal/service/ActionDispatcher.kt), [local API](docs/local-api.md) |
| Job admission, conversation reads and device receipts | [Android backend adapter](app/src/main/java/earth/plugin/android/PluginApi.java) |
| Voice or typed task submission | [Portal launch coordinator](app/src/main/java/earth/plugin/portal/taskprompt/PortalTaskLaunchCoordinator.kt) |

Start by tracing the operation through the pinned Portal source and the Plugin
caller. Name the user requirement that the existing operation cannot meet.
Keep the existing implementation wherever direct delegation meets that
requirement. For an enhancement, identify the one boundary that needs to
change and follow a second caller through it with the enhancement absent.
Preserve the caller’s settings, access requirements, recovery, and critical
path. Then capture the agreed behavior in a regression, run the JVM suite
above and verify the interaction on Android. The fork retains the [upstream license and copyright notice](LICENSE).

The [remote job grant](contracts/portal-job-grant.json) defines which operations a job may send. The handset dispatcher owns what an operation does. Edit the grant and its [value predicates](contracts/PortalJobGrant.java.in) in this repository. To update its packaged copies, run the following command with the application server directory and the harness repository root. During release qualification run the same command without `--write` to verify all three builds use identical definitions. The Android build checks its packaged copy before compilation.

```sh
python3 scripts/sync_portal_job_grant.py --appserver "$APPSERVER_DIR" --operator "$HARNESS_DIR" --write
```

For a phone walk against an isolated loopback runtime, enable its QA login fixture and build the separate `earth.plugin.android.localqa` profile.

```sh
./gradlew :app:assembleLocalQa
python3 scripts/portal_local_qa.py serve --directory app/build/portal-local-qa --runtime-port "$QA_RUNTIME_PORT"
# In another terminal
adb -s "$ANDROID_SERIAL" install -r app/build/outputs/apk/localQa/*.apk
adb -s "$ANDROID_SERIAL" reverse tcp:28765 tcp:28765
```

Build its device tests with `./gradlew -PportalTestBuildType=localQa :app:assembleLocalQaAndroidTest`. Use the normal login, composer and Android assistant. Substitute the actual app build directory if redirected. Rebuild and reinstall when the one-day QA TLS certificate expires. Stop the bridge and remove the ADB reverse mapping when done.

### Device tools and reference

Use the [device guide](docs/portal-device-controls.md) for accessibility setup, overlay controls, local server configuration and ADB queries. The [local API](docs/local-api.md), [event reference](docs/websocket-events.md) and [trigger contract](docs/triggers.md) describe the interfaces for integrations.

## Continuous integration

This project uses GitHub Actions for automated building and releasing.

### 📦 Automated Builds

Every push to the main branch or pull request will trigger the build workflow that:
- Builds the Android app
- Creates the APK
- Uploads the APK as an artifact in the GitHub Actions run

### Verify a release

Download `Plugin.apk` and `Plugin.apk.sha256` from the same release. With Android SDK Build Tools on your path, run

```sh
shasum -a 256 -c Plugin.apk.sha256
apksigner verify --print-certs Plugin.apk
```

The Plugin release certificate SHA-256 digest is
`758c88a7d4f279f04a8af742585bb93610dcb3f0d9a3f6b18a6f9ee307fffaf7`.

Release maintainers sign outside GitHub by default. A fork can opt into tag builds
by provisioning its own `PLUGIN_KEYSTORE_*` Actions secrets and setting
`ENABLE_TAG_SIGNING=true`. Preserve your signing certificate for upgrades. The published release asset is
named `earth.plugin.android-<version>.apk`. The release job checks the identical
`Plugin.apk` download against the digest in `latest.json` and publishes
`Plugin.apk.sha256`. Set the repository variable `ENABLE_R2_MIRROR=true`
only when the optional R2 mirror has credentials configured.

### Verify an Android relaunch

Android owns the selected services. For an ordinary reopen, snapshot the current
user's Accessibility selection and binding, Assistant role holder, assistant
component, and selected and bound voice interactor. Compare each observation
after leaving and returning. The role holder and active voice interactor can
differ. Record the actual lifecycle transition and report a pre-existing
mismatch separately. Changing a selection during the walk invalidates it.

The following walk starts Plugin from the launcher, backgrounds it with Home,
returns, then presses Back from the root and checks that the activity actually
exited before reopening it. Run on an idle handset. On Android versions where
Back backgrounds the launcher activity, the walk reports that limitation.

```sh
python3 app/qa/relaunch.py --serial "$ANDROID_SERIAL"
```

A Settings **Force stop**, `am force-stop`, or `am start -S` can reset system
service selections. Reserve that separate experiment for a disposable fixture.

### Verify bring-your-own-key on Android

Use the disposable `earth.plugin.android.personalqa` package on an Android device. Start with a fresh personal QA install. The test starts at the signed-out Home screen and uses the same device dispatcher as the regular app.

```sh
./gradlew -I app/qa/personal-model.init.gradle -PportalTestBuildType=localQa \
  :app:assembleLocalQa :app:assembleLocalQaAndroidTest
adb -s "$ANDROID_SERIAL" install -r -t app/build/outputs/apk/localQa/*.apk
adb -s "$ANDROID_SERIAL" install -r -t app/build/outputs/apk/androidTest/localQa/*.apk
python3 app/qa/personal_model.py --serial "$ANDROID_SERIAL" \
  --provider-base "$PROVIDER_BASE" --model "$MODEL_ID" \
  --tls-dir app/build/portal-local-qa/host
```

Supply `PERSONAL_EVAL_PROVIDER_KEY` to the host process from your secret store. The disposable app receives a temporary relay key. The relay permits only a version lookup in this test and checks that the model’s answer includes the installed executor version. It then disconnects before the test reopens the app and compares the displayed answer with the saved result.
