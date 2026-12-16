# Start and verify a Plugin task

Use the installed APK’s configured backend and the signed-in QA session. Complete ordinary Plugin sign-in if the app requests it. Keep the selected Android user and device for the whole walk.

Submit a read-only task in Plugin’s composer. For a provider admission check, use the same session and choose this entry point **instead of submitting the prompt twice**.

```bash
prompt_b64="$(printf '%s' 'Open Settings and tell me which Android version is installed. Do not change any settings.' | base64 | tr -d '\n')"
adb -s "$ANDROID_SERIAL" shell content insert \
  --uri content://earth.plugin.android/cloud/tasks/launch \
  --bind prompt_base64:s:"$prompt_b64"
adb -s "$ANDROID_SERIAL" shell content query --uri content://earth.plugin.android/cloud/status
```

A successful insert returns a URI containing `status=success` and `task_id`. Record the job ID and inspect `activeTask` while the task is running. An accepted submission only verifies admission. Reopen the conversation in Plugin Home and compare the saved answer with the device’s Android version. For cancellation coverage, cancel a separate test task and check its terminal state.
