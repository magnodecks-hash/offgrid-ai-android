# OffGrid AI (Ultra-Light Offline Android Chat)

A **100% offline, free, off-the-grid AI chat app** with the AI model bundled directly inside the APK.

- **Zero `INTERNET` permission** — provably offline; no servers, no API keys, no telemetry.
- **Bundled Ultra-Light model:** `SmolLM2-135M-Instruct-Q4_K_M.gguf` (~105 MB), downloaded automatically during the GitHub Actions build.
- **Total APK size:** **~115–125 MB** (app + native `llama.cpp` engine for 32-bit & 64-bit ARM + bundled model).
- **Android compatibility:**
  - `minSdk = 14` (Android 4.0 Ice Cream Sandwich through 4.4.4 KitKat)
  - `targetSdk = 34` (Android 14, and installs on Android 15+)
  - Native ABIs: `armeabi-v7a` (32-bit ARM for older Android 4.x/5.x/8.x devices) and `arm64-v8a` (64-bit ARM for modern phones)
- **Uncensored & customizable:** Editable System Prompt directly inside **Settings**, plus **Import Custom `.gguf` Model** to load any larger uncensored model from device storage (Downloads / SD card) on newer devices.

> **Note on Android 4.0–4.0.3 (API 14–15):** While the APK manifest specifies `minSdk = 14`, modern `llama.cpp` uses C++17 features compiled with **Android NDK r23c** (`android-16` / Android 4.1+ native target). On Android 4.1–4.4.4 KitKat and Android 5.0–15+, the native engine loads directly.

## Features

- Dark, high-contrast UI optimized for small low-resolution screens and modern phones.
- Live streaming token generation with **Stop** button.
- Long-press any message to copy it.
- First launch extracts the bundled `model.gguf` from the APK to internal storage and memory-maps (`mmap`) it for lower RAM usage.
- Adjustable **System Prompt**, **Max tokens**, **Temperature**, and **Context size** (default `1024`, safe for low-RAM devices).

## How to Build the APK Using GitHub Actions

1. Push this folder to a GitHub repository.
2. Open the **Actions** tab on GitHub.
3. Select **Build OffGrid AI APK** → click **Run workflow** (or push to `main`).
   - Optionally override `model_url` with any direct Hugging Face `.gguf` download URL (for example, `SmolLM2-360M-Instruct` or an abliterated uncensored model).
4. Wait ~5–8 minutes for the build to finish.
5. Download **`OffGridAI-UltraLight-APK`** from the completed workflow run's **Artifacts** section.
6. Unzip it and install `app-debug.apk` on your Android device (enable "Unknown sources" if prompted).

## Local Build (Optional)

```bash
mkdir -p third_party app/src/main/assets
git clone --depth 1 --branch b4600 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
curl -fL -o app/src/main/assets/model.gguf \
  "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf"
gradle assembleDebug
```
