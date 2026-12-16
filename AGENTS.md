# Working on the Portal fork

Before proposing an Android change, follow [Work on the client](CONTRIBUTING.md).
Use the upstream revision for the checkout under review. For the current integration baseline,
`git show 11242feb530611fd2bc576982d6f8bcd9ad32393:<path>` reads the adopted Portal source.
Update this reference when adopting a new baseline.

For instance, onboarding can offer to enable a device service. Trace task admission
and operation dispatch separately before deciding which one needs that service.
Carry saved task settings from their existing owner through each launch entry.
A voice input change should end at the same task submission the typed input uses.

Use Plugin in first-party names, source paths, assets, CI and translations. Preserve installed Android identities, persisted keys and third-party endpoints across upgrades. Preserve the [upstream notices](NOTICE.md).

## Publishing to Play

Keep internal architecture, product plans, incident reports and coding-agent skills in the private workspace. Play contains the client source, its tests, public builder and API guides, and required third-party notices. When importing changes, start from Play’s public history and review the staged file list and documentation contents before pushing. Keep private Git history and workspace snapshots out of the import.
