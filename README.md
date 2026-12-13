# MTG Master Scanner

An Android app for digitizing a Magic: The Gathering collection — cards,
binder pages, and sealed products — with Ray-Ban Meta glasses support.

**Current release: v0.3.0** (see Releases for the APK; arm64, Android 10+)

## Modes

The app opens to a menu of three scanning modes, plus a shared Glasses tab:

1. **Individual Cards** — Wear the glasses (or use the phone camera) and
   flip through a deck card by card. Each photo is OCR'd for the card name
   and the collector info line (set code + collector number), resolved to
   the exact printing on Scryfall, and added to a deck list. Identifications
   are spoken back through the glasses. The finished list exports in
   Moxfield bulk-import format (`qty Name (SET) number *F* *CMDR*`).
   Name-only identifications are flagged for review, with a printing
   picker that shows card art so the right printing can be picked.
2. **Binder Pages** — Photograph a full binder page against a grid
   overlay (2×2 / 3×3 / 4×4). Every pocket is identified into the
   collection database with its binder page and slot recorded, so any
   card can be found again physically. Collection exports as CSV.
3. **Sealed Products** — Barcode-scan booster boxes, bundles, and packs
   (live camera, or a still photo from the glasses) into a sealed
   inventory using a bundled product catalog. Unknown UPCs can be taught
   by search; learned mappings persist. Inventory exports as CSV.

## Prices

Cards and collection entries live in a Room database keyed by Scryfall
printing (set + collector number + finish), each carrying its current
TCGplayer market price (via Scryfall) plus a daily price-history row.
"Refresh prices" batch-updates every stored printing. Sealed products
are priced from the bundled catalog snapshot.

## Glasses

Ray-Ban Meta integration uses Meta's Wearables DAT SDK: registration,
camera session, still capture, and spoken confirmations (TTS routes to
the glasses when they're the phone's Bluetooth audio device). The
Glasses tab has a Cards / Sealed toggle that routes each capture to the
OCR or barcode pipeline. Requires Developer Mode in the Meta AI app;
DAT app credentials are read from `android/local.properties`
(`mwdat_application_id` / `mwdat_client_token`), defaulting to
Developer Mode placeholders.

## Building

Builds run with the Gradle wrapper in `android/`:

```
cd android
./gradlew assembleDebug
```

`local.properties` needs `sdk.dir` pointing at an Android SDK (API 35).
Stack: Kotlin, Jetpack Compose, CameraX, Room, ML Kit (barcode +
text recognition), Coil. Package: `com.mtgmasterscanner`.

## Notes and limits

- Foil vs nonfoil can't be detected from a photo — each session has a
  default finish, the finish is spoken on every identification, and any
  card's finish can be flipped in the list.
- OCR of the small collector info line depends on light and angle; the
  review flow is the safety net.
- The sealed catalog is a bundled snapshot, not a live feed.
