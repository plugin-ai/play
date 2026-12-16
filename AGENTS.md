# Working on the Portal fork

Before proposing an Android change, follow [Work on the client](CONTRIBUTING.md).
Use the upstream revision for the checkout under review. For the current integration baseline,
`git show 11242feb530611fd2bc576982d6f8bcd9ad32393:<path>` reads the adopted Portal source.
Update this reference when adopting a new baseline.

For instance, onboarding can offer to enable a device service. Trace task admission
and operation dispatch separately before deciding which one needs that service.
Carry saved task settings from their existing owner through each launch entry.
A voice input change should end at the same task submission the typed input uses.

Use Plugin in first-party names, source paths, assets, CI and translations. Follow the [public offering and naming contract](docs/mobile-offering.md) before changing an installed Android identity, persisted key or third-party endpoint. Preserve the [upstream notices](NOTICE.md).
