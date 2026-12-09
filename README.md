# SendWise Picture Protector

**Privacy-first parental awareness for online adolescent safety — text risk detection + on-device image nudity blur.**

![Android](https://img.shields.io/badge/Android-API%2026%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF)
![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6)
![License](https://img.shields.io/badge/License-MIT-blue)

> **Fork notice:** This project is forked from [NamrataG7/SendWise](https://github.com/NamrataG7/SendWise) (MIT-licensed). The IME shell, warning-overlay UX pattern, metadata-only logging pipeline, device pairing, and parental dashboard are reused directly from that project. Net-new in this fork: on-device NSFW/nudity image classification, an in-keyboard "attach & protect image" flow, a blur-decision overlay, and the `sensitive_image` incident category end-to-end (Android + dashboard). See [Relationship to SendWise](#relationship-to-sendwise) below.

SendWise Picture Protector is a **parental safety tool** — installed with a parent's knowledge and consent on a device they own/manage — that helps reduce two specific risks for adolescents: (1) sending/receiving harmful text, and (2) sending explicit/nude images. It does **not** attempt to detect or report CSAM, and it does **not** covertly monitor message content; every design decision below follows the same privacy-by-design rule as the original SendWise: **the parent dashboard only ever receives metadata (category / severity / action), never message text or image content.**

It is a three-tier system:

- **Tier 1 — Android Keyboard (IME)**: analyzes outgoing text on-device (inherited from SendWise), and now also lets the user attach an image through the keyboard's own picker, scans it on-device for nudity before it's inserted, and blurs it if flagged.
- **Tier 2 — Backend** (Vercel + Redis) accepts only behavioral metadata — now including a `sensitive_image` category alongside the original 5 text-risk categories.
- **Tier 3 — Parental Dashboard** (Next.js + Supabase) shows aggregated risk indicators for both text and image incidents.

---

## Relationship to SendWise

| Capability | Origin |
|---|---|
| IME shell, send-intent detection, sensitive-field exclusion (passwords/banking), live debounced text analysis | Reused from SendWise, unmodified |
| Text toxicity classifier (Random Forest + hybrid JS detectors) | Reused from SendWise, unmodified |
| Warning overlay UX (Edit / Continue) | Reused from SendWise, unmodified |
| Device pairing, metadata-only logging pipeline, parental dashboard | Reused from SendWise, extended with the `sensitive_image` category |
| **On-device NSFW/nudity image classifier** (`media/NsfwImageClassifier.kt`) | **New in this fork** |
| **Image attach button + picker + blur pipeline + 3-way decision overlay** | **New in this fork** |
| Text-model training dataset (`model_training/data/SendWise_Dataset.csv`) | Reused as-is from SendWise. Per the upstream LICENSE's dataset notice, this dataset was scraped from public YouTube/X content in 2025 — it is **not** independently re-licensed by this fork; review platform ToS before any commercial redistribution of the dataset itself (the code that consumes it is MIT). |

The image-classification path ships with a **real, bundled** `.tflite` model (`SafePictureKeyboardApp/app/src/main/assets/models/nsfw_classifier.tflite`, 17 MB, MIT-licensed, sourced from [GantMan/nsfw_model](https://github.com/GantMan/nsfw_model) release `1.2.0`) — see `MODEL_CARD_NSFW.md` for verified tensor shapes/class order and `THIRD_PARTY_LICENSES/nsfw_model-LICENSE.md` for the upstream license text. If this asset is ever missing/corrupted, the classifier fails open (treats all images as non-sensitive) rather than crashing.

---

## Current build/verification status

| Component | Status |
|---|---|
| Parental dashboard (Next.js/TypeScript) | ✅ `npx tsc --noEmit` passes clean — verified both locally and in CI |
| Android app (Kotlin/Gradle) | ✅ **Builds successfully in CI** — [Build APK workflow](https://github.com/NamrataG7/SendWisePictureProtector/actions/workflows/build-apk.yml) compiles the full app (IME, image-blur feature, NSFW classifier, FileProvider) via real JDK 21 + Android SDK + Gradle on every push to `main`. Latest debug APK: Actions tab → latest successful run → Artifacts → `SendWise-debug-apk`. |
| On-device image detection + blur | ✅ **Verified end-to-end on an Android emulator (API 34)**: the NSFW classifier correctly flagged a test image (`isSensitive=true`, `label=sexy`), the stack-blur was applied, and the 3-way decision overlay (Keep Blurred / Send Original / Discard) rendered and functioned correctly. Requires the overlay (`SYSTEM_ALERT_WINDOW`) permission — see [Grant Overlay Permission](#grant-overlay-permission-required). |
| NSFW image classifier | ✅ Real MIT-licensed TFLite model bundled and verified (input/output tensor shapes inspected directly against the shipped binary, and classification confirmed correct on a real test image) |
| Text toxicity model | Inherited from SendWise, unmodified |
| Legal/compliance review | ❌ Not done. Before any public distribution (Play Store, public release), have this reviewed against local parental-monitoring-app regulations, disclosure/consent requirements for the monitored device, and app store policy for safety/monitoring apps. |

### Known issues / not yet fully verified

- **System Photo Picker reliability**: on at least one emulator image, `MediaStore.ACTION_PICK_IMAGES` returned content URIs that could not be read (`SecurityException`, backing Photo Picker module disabled on that image) — this appears to be an environment-specific limitation rather than an app bug, but the real device picker flow should be re-verified on a physical device or a Play-enabled emulator before relying on it. If this recurs, the `ImageBlurUtils.decodeAndDownscale` failure is now handled defensively (fails open, no crash) rather than silently losing the image.
- **`commitContent` host-app support**: only a subset of apps (Gboard-compatible messaging apps) support `InputConnection.commitContent()`; verify the clipboard fallback path actually works in your target apps (WhatsApp, Instagram, SMS).
- **NSFW classifier accuracy on real images**: the bundled model reports ~92% validation accuracy on its own (upstream) test set — not independently re-validated against this app's actual use cases/image distribution at scale (one correct classification has been manually confirmed; broader testing recommended before production use).
- **Parental dashboard deployment**: Vercel/Supabase/Redis env vars are not configured in this environment; the dashboard type-checks but has not been deployed or connected to a live device.

---

## Table of Contents

1. [How It Works](#how-it-works)
2. [Installation](#installation)
3. [Setup on Android](#setup-on-android)
4. [Grant Overlay Permission (Required)](#grant-overlay-permission-required)
5. [Pair with Parent Dashboard](#pair-with-parent-dashboard)
6. [Using SendWise Day-to-Day](#using-sendwise-day-to-day)
7. [Parent Dashboard Features](#parent-dashboard-features)
8. [Privacy Guarantees](#privacy-guarantees)
9. [Development](#development)
10. [License](#license)

---

## How It Works

![SendWise end-to-end flow](docs/how-it-works.png)

### Text risk detection (inherited from SendWise)

1. Child types on the SendWiseKeyboard in any messaging app.
2. Text is buffered in RAM (≤500 chars) and analyzed on-device by a hybrid detector (Random Forest classifier + hardcoded slur triggers + lexicon fallback).
3. When risk is detected, a full-screen **warning overlay** appears with two choices: **Edit Message** or **Continue**.
4. Only behavioral metadata — category, severity, action taken, timestamp, anonymous user hash — is sent to the backend over TLS 1.3.
5. Parents log in to the web dashboard to see aggregate incident trends. **No message content ever leaves the child's device.**

**Risk categories:**

| Category | Examples |
|---|---|
| Harassment | insults, name-calling, personal attacks |
| Threats | violent language directed at a person |
| Hate speech | slurs targeting protected groups |
| Sexual content | unwanted sexual language, coercion |
| Self-harm risk | suicidal ideation, self-injury |

**Severity levels:** high · medium · low

### Image nudity detection + blur (new in this fork)

1. Child taps the **image-attach button** (top-left of the keyboard's suggestion strip) while typing in any messaging app.
2. The keyboard launches a transparent, no-UI picker Activity (`ImagePickerActivity`) — IMEs cannot start an activity-for-result directly, so this activity exists purely to host the system image picker and hand the result back to the keyboard.
3. The picked image is decoded to a `Bitmap` **synchronously, inside that picker activity, before it finishes** — this matters because the picker's read permission grant is tied to the activity's lifetime; decoding later/async in the keyboard service risks the grant already being revoked.
4. The decoded bitmap is classified **entirely on-device** by `NsfwImageClassifier` using a bundled MobileNetV2 TFLite model (`nsfw_classifier.tflite`, sourced from [GantMan/nsfw_model](https://github.com/GantMan/nsfw_model), MIT-licensed) — no image ever leaves the device, no cloud inference, no network call.
5. The model outputs 5-class probabilities (`drawings, hentai, neutral, porn, sexy`). The image is flagged **sensitive** when `porn + hentai + sexy` probability mass is `≥ 0.5` (configurable).
6. **If flagged:** a dependency-free stack-blur (`ImageBlurUtils`, no RenderScript) is applied to a downscaled copy, and a full-screen **Image Warning overlay** appears showing the blurred preview with three choices:
   - **Keep Blurred** — inserts the blurred image into the chat
   - **Send Original** — inserts the unblurred image (disabled entirely when a supervised/parental-consent child profile has moderation enabled — the child cannot bypass the blur in that mode)
   - **Discard** — cancels, nothing is inserted
7. **If not flagged:** the original image is inserted directly, no interruption.
8. The chosen image is committed into the focused text field via `InputConnectionCompat.commitContent()` (works in Gboard-compatible messaging apps), with a clipboard-paste fallback for apps that don't support rich content commit.
9. Same privacy rule as text: only metadata (category `sensitive_image`, severity, action — `edited` / `sent_anyway` / `cancelled`) is logged to the parent dashboard. **The image itself is never uploaded, stored, or logged — only the moderation decision.**
10. If the model asset is ever missing or fails to load, the classifier **fails open** (treats the image as non-sensitive) rather than blocking the user or crashing.

See `MODEL_CARD_NSFW.md` (bundled at `SafePictureKeyboardApp/app/src/main/assets/models/MODEL_CARD_NSFW.md`) for verified tensor shapes, class order, and decision-logic details.

---

## Installation

### Step 1 — Parent creates an account

1. Open **https://sendwise-lac.vercel.app** in any browser.
2. Click **"Create one"** under the login form.
3. Sign up with your email + password.
4. (If email confirmation is enabled on Supabase) click the confirmation link in your inbox.
5. You now see the empty dashboard: **"No devices linked yet"**.

### Step 2 — Download the APK for the child device

1. Go to **https://github.com/NamrataG7/SendWisePictureProtector/actions**.
2. Click the most recent green ✅ **Build APK** run.
3. Scroll to the bottom → **Artifacts** section → download **`SendWise-debug-apk`** (a `.zip`).
4. Unzip to obtain `app-debug.apk`.
5. Transfer to the child's Android phone by email, Google Drive, USB, or `adb install`.

---

## Setup on Android

Tested on **Redmi Note 7 Pro (MIUI 12 / Android 10)**. Steps are similar for most Android phones.

### Step 3 — Install the APK

1. On the child device, tap the transferred `app-debug.apk` file.
2. If prompted **"Install from unknown sources"** — enable it for your file manager or browser.
3. On MIUI you may see **"This app was built for an older version of Android"** — tap **Install Anyway**.
4. After install, find **SendWiseKeyboard** in the app drawer and open it once (this initializes settings).

### Step 4 — Enable SendWiseKeyboard as your keyboard

1. Go to **Settings → Additional Settings → Languages & Input → Manage Keyboards**.
2. Toggle **SendWiseKeyboard** to **on**.
3. Android will show a security warning — this is normal for any IME.
4. Now open the notification shade → tap the **keyboard picker** icon → select **SendWiseKeyboard**.
5. Open any messenger (WhatsApp, SMS, Instagram DM, etc.) — the SendWise keyboard should appear.

---

## Grant Overlay Permission (Required)

**This step is critical.** Without overlay permission, the pre-send warning popup cannot appear over other apps.

### On MIUI / Xiaomi

1. Open **Settings → Apps → SendWiseKeyboard → Other permissions**.
2. Enable **"Display pop-up windows while running in background"**.
3. Enable **"Display pop-up window"**.
4. Enable **"Draw over other apps"**.

### On stock Android

1. Open **Settings → Apps → SendWiseKeyboard → Advanced → Display over other apps**.
2. Toggle **Allow display over other apps** to **on**.

### On Samsung One UI

1. Open **Settings → Apps → SendWiseKeyboard → Appear on top**.
2. Toggle **Allow permission** to **on**.

If the warning still doesn't appear as a full-screen popup after granting these, SendWise falls back to a toast + suggestion-strip banner so the child is still warned.

---

## Pair with Parent Dashboard

### Step 5 — Generate a 6-digit code on the child device

1. Open the **SendWiseKeyboard** app icon from the app drawer.
2. Tap **Settings → Parental Link**.
3. Tap **"Generate Pairing Code"**.
4. A large **6-digit code** appears (e.g. `847293`) with a **15-minute countdown**.

### Step 6 — Enter the code on the parent dashboard

1. On the parent device, log in to **https://sendwise-lac.vercel.app**.
2. Click **"Link a Child Device"** (or go to `/pair`).
3. Enter the 6-digit code from the child device.
4. (Optional) type a name for the child device.
5. Click **Submit**.
6. ✅ Dashboard shows **"1 device linked"**. From now on, every incident on the child device streams here.

---

## Using SendWise Day-to-Day

### On the child device

- Type normally in any messenger. SendWiseKeyboard autocompletes and behaves like a regular keyboard.
- When risky language is detected before send:
  - A **suggestion-strip banner** turns red with the category and severity.
  - A **full-screen warning popup** appears (if overlay permission is granted).
  - The child taps **Edit Message** (revise) or **Continue** (send anyway).
- To send a picture, tap the **image icon** in the keyboard's suggestion strip:
  - Pick a photo in the system picker.
  - If it's flagged as sensitive, a **blur warning overlay** appears with **Keep Blurred / Send Original / Discard**.
  - Otherwise the photo is inserted immediately, no interruption.
- All choices (text and image) are logged to the parent dashboard as metadata only.

### On the parent dashboard

- **Home page** → incident feed with per-message/per-image cards, category filters (including `sensitive_image`), critical alerts banner, and CSV export.
- **View Insights** → 4-chart aggregated view: 30-day trend, category distribution, severity donut, edited-vs-sent ratio.
- **Unlink Device** → detach a linked child at any time. Also wipes their incident history.
- **Sign out** → top-right corner.

---

## Parent Dashboard Features

| Feature | Description |
|---|---|
| Multi-parent auth | Supabase-backed sign-up and login |
| Multi-child pairing | Link multiple child devices per parent account |
| Live incident feed | Real-time updates from child's SendWiseKeyboard (text + image incidents) |
| Category filters | Filter by harassment, threats, hate speech, sexual content, self-harm, and `sensitive_image` |
| Critical alerts banner | Prominent alert for high-severity incidents |
| Redacted content view | Displays "Message content is private" — no text or image content ever shown |
| CSV export | Metadata-only report for record-keeping |
| Behavioral insights | 30-day trend, category distribution, severity breakdown, action ratio |
| Unlink device | One-click detach + history wipe |
| Sign out | Standard Supabase session termination |

---

## Privacy Guarantees

Enforced at every layer:

| Layer | Enforcement |
|---|---|
| Android buffer | 500-char RAM buffer (text), cleared after inference |
| Sensitive fields | Skipped entirely — passwords, PINs, email/URI fields, banking/UPI apps |
| Image classification | Runs entirely on-device via bundled TFLite model — no image upload, no cloud inference, image bytes never logged |
| Network payload | Never includes text/message/content fields, and never includes image bytes |
| Server ingest | `/api/violations` rejects any payload with `text`, `message`, or `content` fields |
| Server storage | Only metadata: `user_id_hash`, `timestamp`, `category` (including `sensitive_image`), `severity`, `action`, `session_id` |
| Dashboard UI | Renders only metadata + shield-icon redaction notice |
| Transport | HTTPS + TLS 1.3 preferred (TLS 1.2 fallback) |
| Identity | `user_id_hash = SHA-256(Android_ID + per-device Keystore-backed random salt)` |

---

## Development

### Requirements

- Android Studio Ladybug (2024.2.1) or later, or GitHub Actions builds
- JDK 21
- Android SDK API 34
- Node.js 20+ for dashboard development
- Python 3.12 + scikit-learn 1.5 for model training

### Local setup

```bash
git clone https://github.com/NamrataG7/SendWisePictureProtector.git
cd SendWisePictureProtector

# Dashboard
cd parental-dashboard
npm install
cp .env.example .env.local  # fill in Supabase + Redis credentials
npm run dev                 # http://localhost:3000

# Android
cd ../SafePictureKeyboardApp
./gradlew assembleDebug     # apk output: app/build/outputs/apk/debug/app-debug.apk
```

### Repository structure

```
SendWisePictureProtector/
├── SafePictureKeyboardApp/   # Android IME (Kotlin) — text risk detection (inherited)
│                             #   + on-device image nudity detection/blur (new in this fork)
│   └── app/src/main/java/com/safekeyboard/
│       ├── ime/              # SafeKeyboardIME, SendIntentDetector
│       ├── media/            # NsfwImageClassifier, ImageBlurUtils, ImageHandoff (new)
│       ├── nlp/               # ToxicityAnalyzer, EnhancedToxicityAnalyzer (inherited)
│       ├── ui/                # MainActivity, ImagePickerActivity, WarningOverlayManager,
│       │                      #   ImageWarningOverlayManager (new), SettingsActivity
│       ├── network/           # ViolationLogger (metadata-only)
│       └── utils/             # PreferencesManager
├── parental-dashboard/       # Next.js 14 web app
├── model_training/           # Python trainer + dataset (text toxicity model)
├── shared/detection-library/ # Auxiliary JS detectors
├── docs/                     # Diagrams & assets
├── THIRD_PARTY_LICENSES/     # Upstream licenses for bundled models (e.g. nsfw_model)
├── .github/workflows/        # APK build CI
├── README.md
├── CONTRIBUTING.md
├── SECURITY.md
└── LICENSE
```

---

## License

MIT. See [LICENSE](./LICENSE).
