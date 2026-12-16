# Plugin Mobile offering

One mobile repository owns the handset clients. The existing Gradle root and `app/` remain the Android build entry point so a contributor can build from a clean clone with the documented command. `ios/` owns Apple platform work. `contracts/` contains checked-in wire definitions with named owners. The existing Portal job grant describes Android operations. An iOS capability must earn its own implementation and test before it is advertised.

## What the user buys or builds

| Distribution | Who runs identity, planning and job storage | Who provides model access | Status |
| --- | --- | --- | --- |
| Plugin Android | Plugin | Plugin | Default client build |
| Custom Android distribution | Operator supplies compatible identity and runtime services | Operator configures its worker | Client build profile available. Backend deployment is separate. |
| Independent builder with a model key | Android owns the local task and its result | The phone uses the builder’s provider key | Android with a compatible HTTPS chat-completions provider. |
| Personal provider on Plugin | Plugin | Account holder selects a provider and pays it directly | Proposed |
| Plugin iOS | Same backend contract as Android, with its own installation identity | Same provider policy as the account | Platform design |

A new builder's first success is a saved answer to a harmless question about their phone. A second entry point is a local read-only device ping, useful to someone building an integration before creating a hosted account. Model choice and backend choice are independent. Neither changes what the person authorized the handset to do.

## One task, two owners

1. Voice produces an editable draft. Sending it and sending typed text enter the same admission path.
2. The backend associates one job with the account, conversation and submitting installation. Its worker plans against the capabilities of that installation. Work that needs the phone's app state goes to that phone. Work owned by the backend, such as persisting a schedule, stays there.
3. The handset executes an authorized command through its platform dispatcher and returns the operation receipt. A missing permission or protected screen can pause the job. Reopening the conversation reads the persisted state and answer.
4. Providers supply inference behind the worker. A model change must preserve the job identity, device permissions, confirmation rules and action receipts. A provider failure after a device action must not cause that action to execute again.

## Bring your own model key

**Use my own model** opens a local workspace with one task, a composer and its saved result. No Plugin identity or operator-run server is required. The builder enters an HTTPS API base, an exact model ID and a key. Android Keystore protects the key and local task data. The provider receives the prompt and the requested device observations. Changing providers clears the previous workspace before any data is sent to the new recipient.

The phone owns local admission and progress. The provider proposes structured tool calls. The existing Android grant and Portal dispatcher own command validation, readiness and effects. Before dispatch, record the uncertain-effect boundary. After dispatch, record its receipt before another model call. On process loss, reopen the saved result or show what was interrupted. Never automatically replay an uncertain action. Dictation and typing use the same submission. Managed history, scheduling and cloud identity remain on the managed path.

Qualify with a clean installation, a real hosted model requesting a device operation and a saved answer after reopen with the provider disconnected. Check incompatible endpoints, malformed commands, removal, interruption and refusal of redirects independently.

Design the optional hosted account setting as **Settings → Model provider**. The person chooses a supported provider and model, sees which service will hold the credential and what observations can reach that model, and explicitly saves the choice. The backend stores an account-scoped secret and returns a redacted connection record. The worker resolves it for the admitted turn. The client receives the connection ID and status. Keep raw credentials out of APKs, transcripts, analytics and action receipts.

The compatibility check exercises tool calling and, where required, image input. An incompatible model or revoked key produces a recoverable provider error in the same conversation. Switching to a billable alternative requires the account holder's choice. Disconnect prevents new use and preserves past results. Launch evidence is a real provider-backed task, isolation between two accounts, revocation, and reopening a saved answer without another provider call. This hosted account setting is a separate proposal. Android personal mode already accepts a key locally.

## Publication and contributor contract

The root README links each available path to a working command. Describe iOS and personal provider access as available once their own acceptance walks pass. Publish source corresponding to the Android binary and its license. Use Plugin in first-party source, names, paths, strings, distribution assets and CI. Preserve upstream provenance, Android's installed service identity, existing storage readers and third-party wire values where their exact spelling is required. Never relabel an external recipient as Plugin. A future identity migration must demonstrate that the handset still binds the selected services and reads existing state after an in-place upgrade.
