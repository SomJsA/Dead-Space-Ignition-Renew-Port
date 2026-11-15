# PC XBLA unlock path

The completion screen reached the title's Xbox Live Arcade unlock offer. The generated call path is:

```text
ui_type = 1
offer_id = (0x58410A7B << 32) | 1
```

That is the standard XBLA trial-to-full-content offer for Dead Space: Ignition. The external ReXGlue build now handles `XamShowMarketplaceUI` and `XamShowMarketplaceUIEx` instead of leaving them as stubs:

- a visible PC run gets an `Unlock` / `Cancel` prompt;
- headless or windowless runs apply the unlock automatically;
- the runtime sets `kernel.license_mask = 1` while the title is running;
- the decision is written to `<user root>\marketplace\58410A7B.license`.

The project launcher detects that marker and passes `--kernel.license_mask=1` on later launches. It also accepts `-UnlockXbla` to enable the full-content path explicitly:

```powershell
.\scripts\run-pc.ps1 -UnlockXbla
```

This is a local entitlement emulation for the offline port. It does not contact Xbox Live or claim an official network achievement. The focused ReXGlue source change is currently in the external SDK checkout used for the build; the generated PC binary has been rebuilt and smoke-tested for a 10-second run with the license mask enabled.
