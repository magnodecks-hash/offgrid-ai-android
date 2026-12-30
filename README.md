# Tlamatini v2.0 — Offline AI & Verified MTG Companion for Android

**Tlamatini** *(Nahuatl for "The Wise One" / "Knower of Things")* is a 100% offline-first, uncensored AI chat app and verified **Magic: The Gathering** Oracle & Rulings companion designed for **Android 4.0+ (`minSdk = 14`, native engine API 16+) through Android 15+ (`targetSdk = 34`)**, tuned to stay **crash-safe on 1 GB RAM** devices.

## Highlights

- **Crash-Safe Offline AI (1 GB RAM Tuned):** Bundles **`SmolLM2-360M-Instruct` (Q4_K_M, ~271 MB)** via static `llama.cpp` (`armeabi-v7a` + `arm64-v8a`) with low-RAM defaults (`ctx = 512`, `batch = 64`, `mmap = true`), zero app filtering, editable uncensored system prompt, and custom `.gguf` import.
- **Preloaded Offline Scryfall MTG Database (~35,000+ Unique Cards + Official Rulings):**
  - Pre-packed inside the APK (`mtg.db.gz`), extracted on first launch for instant offline search.
  - **Strict Anti-Hallucination Rule:** Any MTG card/ruling query checks the local SQLite database first. Missing cards are never guessed — the app tells you to connect and update the internal database.
  - **Built-In "Update MTG Database" Button:** Connects to Scryfall's official Bulk Data API **only** when you tap it.
- **Deck Builder (`Decks` Tab):** Create/delete decks, verified database card suggestions by format, color identity & role (Lands, Ramp, Removal, Draw, Counterspells, Board Wipes, Creatures), plus plain-text Decklist Import & Copy.
- **Native C++ Activation Lock & Daily PIN:**
  - One-time **strictly case-sensitive** activation code verified via salted multi-round SHA-256 inside compiled native C++ (never stored in plain text).
  - Optional daily 4–6 digit PIN + **Auto-Lock Timer** (`Immediate`, `1m`, `5m`, `15m`, `Never`).
  - AES-256 encrypted local chats and long-term cross-chat memory notes.
- **Bilingual American English & American Spanish (`EN | ES`):** Instant toggle in the header and lock screen.
- **All 8 Extras Built In:** One-tap Copy/Paste everywhere, Plain-Text Deck Import/Export, Built-in 2–4 Player Life Counter & Coin/D6/D20 Dice Roller, Text Size Slider (`A- / A+`), Quick Action Chips, JSON Backup & Restore, One-Tap **Free RAM (Unload AI)** button, and Auto-Lock Timer.
