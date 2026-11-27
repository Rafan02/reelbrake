# ReelBrake — Stop Instagram Reels Doomscrolling (Web + Android)

ReelBrake breaks the Instagram Reels scroll loop using **4-stage progressive friction**, while keeping Instagram DMs, regular feed, and profile completely usable.

This monorepo contains:
1. **Desktop Browser Extension + Companion Web App** (`extension/`, `web/`, `server/`) — Manifest V3 extension for Opera / Chrome / Brave / Edge + optional local dashboard.
2. **Native Android App** (`android/`, `.github/workflows/android-release.yml`) — Kotlin + Jetpack Compose app with an Instagram-only `AccessibilityService` overlay, **$0-cost friend sharing**, and **automatic GitHub Releases updates + notifications**.

---

## 4-Stage Progressive Friction

1. **Stage 0 — Aware Counter Pill (`0%`)**: Floating corner pill showing reels watched, active time, and a 1-tap **Leave** exit back to DMs/Home.
2. **Stage 1 — Dim / Grayscale Fade (default `50%`)**: Grayscale desaturation on Desktop Web; pass-through warm matte dim veil on Android to lower bright video dopamine pull.
3. **Stage 2 — Mindful Breathing Pause (default `80%`)**: Full-screen frosted breathing countdown with your personal intention and a recommended **Step away now** exit.
4. **Stage 3 — Hard Brake Lock (`100%` or Quiet Hours)**: Stops Reels with clickable 2-minute off-screen resets, optional anti-paste reflection unlock (disabled in Strict Lock Mode), and automatic midnight-only rollover (no manual reset loophole).

---

## Android App: Free Cloud Build, Sharing & Auto-Updates via GitHub

You do **not** need Android Studio or Java installed on your PC. GitHub Actions compiles, tests, signs, and publishes the `.apk` for free!

### 1. Push to a Public GitHub Repo & Add Signing Secrets (One-Time)
1. Create a **public** repository on GitHub (e.g. `https://github.com/Rafan02/reelbrake`).
2. In your GitHub repo → **Settings → Secrets and variables → Actions → New repository secret**, add:
   - `SIGNING_KEYSTORE_BASE64`: contents of `signing/SIGNING_KEYSTORE_BASE64.txt` (generated locally, never committed).
   - `SIGNING_PASSWORD`: the keystore password saved in `signing/SIGNING_SETUP.txt`.
3. Push `main` and push your first release tag:
   ```powershell
   git push -u origin main
   git tag v1.0.0
   git push origin v1.0.0
   ```
4. Within ~3 minutes, **GitHub Actions** publishes `reelbrake-android-v1.0.0.apk` under **Releases**!

### 2. Install & Share With Friends ($0 Cost)
- Send your friend `https://github.com/<your-username>/reelbrake/releases/latest` (or use the **Share Download Link** button inside the app).
- On Android 13–15 first install: tap **1. App Info → top-right ⋮ → Allow restricted settings**, then **2. Accessibility → ReelBrake → Turn ON**.
- Whenever you push a new tag (e.g. `v1.0.1`), GitHub builds the signed update and every installed phone gets an **Update Available** notification with 1-tap in-app download & install!

---

## Desktop Companion Web App & Extension

- Run `python server/server.py` (or double-click `start.bat`) and open `http://127.0.0.1:4580`.
- Load `extension/` unpacked via `opera://extensions` or `chrome://extensions`, or package a store ZIP with `python server/package_extension.py`.

## Run Local Verification Tests

```powershell
python -m unittest discover -s test -v
```
