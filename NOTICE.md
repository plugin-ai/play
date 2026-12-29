# Source credits

Plugin for Android is a modified fork of MobileRun Portal (formerly DroidRun Portal). Original copyright © 2025 Niels Schmidt. The adopted Android baseline is [11242feb530611fd2bc576982d6f8bcd9ad32393](https://github.com/droidrun/mobilerun-portal/tree/11242feb530611fd2bc576982d6f8bcd9ad32393). Its [license and copyright notice](LICENSE) accompany this fork.

The separate [mobile automation framework](https://github.com/droidrun/mobilerun) informed the contributor paths for hosted and custom setups. Its framework license does not replace the Android fork's license. Bundled speech assets and dependencies retain their respective licenses.

## What Plugin adds

MobileRun Portal supplies the Android Accessibility service, inspection overlay, local device APIs and actions such as tapping, swiping and entering text. Plugin builds on this Android executor.

| Area | Adopted Portal baseline | Plugin |
| --- | --- | --- |
| Starting a task | Connect an automation client to the device APIs | Type or dictate a task in the Android app |
| Model connection | An external controller can plan device actions | Run the tool loop in the app with a personal provider key or use the managed backend |
| Returning to a task | The controller owns the task history | Reopen the latest personal result on the phone or return to a managed conversation |

See the [upstream feature list](https://github.com/droidrun/mobilerun-portal/blob/11242feb530611fd2bc576982d6f8bcd9ad32393/README.md) and [Plugin device API](docs/local-api.md).
