# Plugin for iOS

This directory is the home for the planned iOS client. There is no installable iOS build in this revision.

The first vertical slice is a signed-in conversation on an iPhone. Send a typed request, execute one action the app exposes through an authorized iOS API, return its receipt, quit and reopen, and display the same saved answer. Then add dictation to the same submit action. Qualify this on an ordinary installation and document the iOS version and available device actions before publishing setup instructions.

Use the same identity, admission and conversation APIs as Android. Advertise only capabilities the installed client can actually perform. The Android Accessibility dispatcher remains Android-specific. A desktop-attached test device is a separate execution environment and must be labelled as such in any developer tooling.

See the [mobile offering](../docs/mobile-offering.md).
