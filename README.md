# MilesBook

Prem's personal Android app. No paystub matching. Saves current trip details
from Omnitracs **PRE PLANNED LOAD** photos only.

Package: `com.bhullarp.milesbook` · Version **1.1.0 (2)**, shown on the home
screen and in Backup/Settings.

**Separate from RigRoute, completely.** No Firebase, no cloud account, no
google-services.json, no paid plan. RigRoute Firebase rules can change again
and again — MilesBook is not connected to it at all.

## How it works

1. Tap **New preplan photo** → camera opens in the app.
2. Take photo of page 1. The app reads it (on-device ML Kit OCR, no API key,
   works offline) and **itself asks: take photo of next page?**
3. Take page 2 (miles / commodity / instructions), add more pages if needed,
   or tap **Done — check details**.
4. Extracted fields: manifest #, trailer # (from label or special
   instructions, e.g. `954287`), load-at company/city/prov, deliver-to
   company/city/prov, pickup date/time, delivery date/time, extra stops,
   commodity, loaded / empty / bobtail miles, special instructions.
   Every field is editable — fix anything OCR read wrong (glare/angle).
5. **Save trip — delete photos** → extracted details save on the phone
   (Room database) and **the photos are deleted**. Only details are kept;
   trip screens never show old photos. Cancelling before save also deletes
   the temporary photos, and leftovers are cleaned on app start.
6. Trips list shows totals (loaded/empty/bobtail), search by
   manifest/trailer/city, tap a trip for full details.

Tips for good OCR: straight-on photo, fill the screen, avoid glare/reflection.

## Backup to Google Drive

Gear icon (top right) → **Backup — Google Drive**. Backup contains trip
details only, never photos.

- **Backup now — save to Google Drive**: creates `milesbook-backup-YYYY-MM-DD.json`
  (restore file) + `.csv` (view in Sheets/Excel), opens Android share list —
  choose **Google Drive** and the folder.
- **Save backup file (JSON / CSV)**: save picker instead — choose Drive
  (or any folder) and file name. This records "Last backup saved".
- **Restore backup file**: pick a MilesBook `.json` or `.csv` from Drive.
  Trips with the same ID are replaced, others are added. Nothing is deleted.
- Screen shows **last backup saved**, **last export created**, and
  **next auto-backup due**.

### Auto-backup: Off / Daily / Weekly

In Backup screen choose **Off**, **Daily**, or **Weekly**.

- On schedule, MilesBook creates the backup files and sends a
  **"MilesBook backup ready" notification**. Tap it → Backup screen →
  **Backup now** → choose Google Drive.
- Honest limit: Android cannot silently upload to Prem's Drive without
  Google sign-in / Drive API setup inside the app, and a share/save intent
  cannot run silently. So auto-backup is *scheduled export + one tap to
  save to Drive* — no fake silent upload is claimed.
- Allow notifications when asked, otherwise the file is still created and
  the Backup screen shows it is ready / next due date.
- **Backup now** button works any time, whatever the schedule.

## Install

GitHub repo → **Actions** → latest **Build MilesBook APK** run →
artifact **MilesBook-APK** → download, unzip, install the APK.
Allow "install unknown apps" for your browser/files app if Android asks.
Updates install over the old version **only if signed with the same key**
(see signing secrets below) — do not uninstall, that deletes saved trips.
Upgrading from 1.0.0 keeps trips (database migration drops photo/cloud
columns only).

## Signing secrets (stable updates)

One sideload keystore was generated for MilesBook
(`milesbook-sideload.keystore`, kept out of git). **Prem: keep your own
backup copy of that file + its password** — losing it means future APKs
cannot update over the installed app.

GitHub repo → **Settings → Secrets and variables → Actions → New repository
secret**, add these 4 (values are in the local `secrets-for-github/` folder,
one file per secret, copy the whole file content):

- `MILESBOOK_KEYSTORE_BASE64`
- `MILESBOOK_KEYSTORE_PASSWORD`
- `MILESBOOK_KEY_ALIAS`
- `MILESBOOK_KEY_PASSWORD`

The Actions workflow verifies the keystore decodes and opens before building,
and warns if secrets are missing (debug-signed fallback).

## Build locally

JDK 17 + Android SDK 35, then `gradle testDebugUnitTest assembleDebug`
(Gradle 8.9). Unit tests: OCR parser (Prem's sample preplans) and backup
JSON/CSV round-trip.
