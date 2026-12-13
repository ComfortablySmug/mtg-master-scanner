# MTG Master Scanner — Status

**v0.3.1 BUILT & PUBLISHED Dec 13, 2026** (Mac build, BUILD SUCCESSFUL; APK md5 527464945dd8afcfc07d5a94e82348aa).
APK: `releases/MTGMasterScanner-0.3.1.apk` (99 MB, arm64-v8a only) + Google Drive file `1Cc2C1lixrHeydc0-tVJHssPSxUViL1qB`.
GitHub: **github.com/ComfortablySmug/mtg-master-scanner** (public; v0.3.1 release carries the APK; v0.3.0 release also still up).
Mac copies: `~/Documents/MTGMasterScanner-0.3.1.apk` + source tree at `~/Documents/mtg-master-scanner/`.
v0.3.1 = the four identification-correctness fixes listed at the bottom of this file, shipped.
Source: `android/` in this workspace (folder name predates the rename) and Mac `~/arch-builds/mtg-card-scanner/`.
Tracked item: goal_899f3a02cee2. Supersedes the v0.1.0 card-only build (removed from releases/).

## The app (package com.mtgmasterscanner)
Startup Home menu with three modes, plus a shared Glasses tab:

1. **Individual Cards** — glasses or phone photo → ML Kit OCR of the card
   name + collector info line (set code / collector number) → Scryfall
   exact-printing resolution → deck session list → Moxfield bulk-import
   export (`qty Name (SET) number *F* *CMDR*`) via share/clipboard.
   Name-only identifications are flagged; a printing picker with art
   thumbnails resolves them.
2. **Binder Pages** — phone photo aligned to a grid overlay (2×2 / 3×3 /
   4×4) → each pocket runs the card pipeline → stored in the Collection
   with binder page + slot recorded → CSV export.
3. **Sealed Products** — the original sealed scanner merged in: live
   CameraX barcode analysis + glasses still-photo barcode scan → UPC →
   bundled catalog (assets/lookup.json, ~240 products) → confirm-add
   sheet (qty / paid price / location) → inventory with market values +
   CSV export. Unknown UPCs park for teach-by-search (learned mappings
   persist), exactly like the sealed app.

**Database** — Room (`master-scanner.db`, v2): deck sessions + the
collection; each card entry pins a Scryfall printing + finish with the
current TCGplayer market price (Scryfall usd/usd_foil) and a daily
price-history row per printing. "Refresh prices" batch-refetches all
stored printings via Scryfall /cards/collection. Sealed inventory keeps
its own JSON store + catalog repricing (as in the sealed app).

**Glasses** — DAT SDK 1.1.0 layer copied from the sealed scanner
(package `com.mtgmasterscanner.glasses`); registration callback scheme
`mtgmasterscanner`; credentials default to "0" = Developer Mode. The
Glasses tab has a Cards | Sealed toggle routing captures to the OCR or
barcode pipeline; matches are spoken back via TTS.

## Stack
Kotlin + Compose + CameraX; minSdk 29, compile/target 35; AGP 8.6.1,
Kotlin 2.2.20; Room 2.8.4 (KSP 2.2.20-2.0.4); ML Kit barcode-scanning
17.3.0 + text-recognition 16.0.1; Coil 2.7.0. arm64-v8a ABI filter keeps
the APK at ~99 MB.

## Build recipe (Mac only — JVM networking is intercepted in the VM)
1. Sync `android/` to Mac `~/arch-builds/mtg-card-scanner/` by scp, file
   by file (bulk transfers through the Tailscale proxy are flaky; files
   ≥256 KB go in ≤64 KB chunks with retries, verified by md5).
2. `local.properties`: `sdk.dir=/Users/smugindustries/arch-builds/android-sdk`
3. `JAVA_HOME=~/arch-builds/jdk/Contents/Home ./gradlew assembleDebug`
4. APK returns in 2 MB scp chunks + md5 verification, then Drive upload.

## Not yet done / known limits
- **Not installed or device-tested yet.** Pending: install on the S24
  Ultra, Meta AI Developer Mode ON, register glasses in the Glasses tab,
  first real scans in all three modes.
- OCR info-line accuracy on real cards/glare is unproven — the review
  flow exists because of this.
- Foil vs nonfoil can't be detected from a photo: session default
  (starts on Foil) + spoken finish + per-card toggle.
- Binder grid assumes the page fills the frame aligned to the overlay;
  cells are inset 7% to dodge pocket borders.
- Sealed prices come from the bundled catalog snapshot (Dec 2026), not a
  live feed — same as the sealed app; a catalog refresh is a data task.
- DAT photo rate limit (~10/min) and Gen 2 stream behavior carry over
  from ~/workspace/mtg-scanner/INTEGRATION_NOTES.md.

## v0.3.1 fixes (Dec 13, 2026, post-v0.3.0 code review — SHIPPED in v0.3.1)
- Exact-printing resolution now cross-checks the OCR'd name against
  the resolved card (canonical + flavor/reskin + front-face names,
  small edit-distance allowance); a misread info line that resolves
  to a different real card is flagged needsReview instead of entering
  silently — binder scans especially.
- Collector-number suffix letters (123a) now match in either case
  (the rarity regex runs on an uppercased line).
- Binder duplicates no longer merge across pockets: same card in a
  different page/slot is its own located entry; merging propagates
  needsReview.
- Toggling foil/nonfoil no longer clears needsReview.
