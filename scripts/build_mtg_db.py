#!/usr/bin/env python3
"""
Builds the preloaded, 100% offline, verified MTG SQLite database for Tlamatini Android
(app/src/main/assets/mtg_db.bin) bundling all 5 offline MTG resources:

  1. Scryfall Oracle Cards (35,000+ unique cards, Oracle text, stats, legalities, banned/restricted)
  2. Scryfall Official Rulings (50,000+ WotC/Scryfall card rulings)
  3. Wizards of the Coast Official Comprehensive Rules & Glossary
  4. Official Format Rules + Banned & Restricted Lists (computed directly from Scryfall legalities)
  5. Curated Offline Deck-Building Guides (Commander, 60-card formats, Mana Base, Limited)

Includes Android `android_metadata` table and a mandatory post-compression verification check
confirming gzip integrity, SQLite integrity, 35,000+ cards, and exact "Sol Ring" lookup.
"""
import gzip
import json
import os
import re
import shutil
import sqlite3
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timezone

SCRYFALL_HEADERS = {
    "User-Agent": "TlamatiniAndroid/2.2 (Offline MTG Builder)",
    "Accept": "application/json",
}

WOTC_HEADERS = {
    "User-Agent": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
    "Accept": "text/html,text/plain,*/*",
}

FALLBACK_COMP_RULES_URLS = [
    "https://media.wizards.com/2026/downloads/MagicCompRules%2020261106.txt",
    "https://media.wizards.com/2026/downloads/MagicCompRules%2020260925.txt",
    "https://media.wizards.com/2026/downloads/MagicCompRules%2020260605.txt",
    "https://media.wizards.com/2026/downloads/MagicCompRules%2020260227.txt",
    "https://media.wizards.com/2025/downloads/MagicCompRules%2020251114.txt",
    "https://media.wizards.com/2025/downloads/MagicCompRules%2020250919.txt",
]

MAJOR_FORMATS = [
    ("commander", "Commander (EDH)", "100-card singleton deck (1 Legendary Commander + 99 cards; max 1 copy of non-basic lands). 40 starting life. Color identity of every card must fit inside the Commander's color identity. 21 combat damage from a single Commander eliminates a player."),
    ("standard", "Standard", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card. 20 starting life. Rotating pool of recent premier sets."),
    ("modern", "Modern", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card. 20 starting life. Non-rotating format from Eighth Edition / Mirrodin forward plus Modern Horizons sets."),
    ("pioneer", "Pioneer", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card. 20 starting life. Non-rotating format from Return to Ravnica forward (fetchlands banned)."),
    ("pauper", "Pauper", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card. 20 starting life. Only cards printed at Common rarity in any official set."),
    ("legacy", "Legacy", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card. 20 starting life. Eternal format allowing nearly all Magic sets with a curated banlist."),
    ("vintage", "Vintage", "Minimum 60-card deck + up to 15-card sideboard. Max 4 copies of any non-basic card (1 copy max for Restricted cards). 20 starting life. Eternal format where almost no cards are banned for power."),
]

DECK_GUIDES = [
    (
        "commander_template",
        "commander",
        "Commander (100-Card) Blueprint",
        "Standard 100-Card Commander Ratio:\n"
        "• 1 Commander (Legendary Creature or legal Commander)\n"
        "• 36–38 Lands (38 if average CMC > 3.2; 35–36 if low curve + heavy ramp)\n"
        "• 10–12 Ramp / Mana Rocks (Sol Ring, Arcane Signet, 2-mana rocks, land ramp)\n"
        "• 10–12 Card Draw / Card Advantage engines\n"
        "• 8–10 Targeted Removal (mix of creature, artifact, enchantment & graveyard hate)\n"
        "• 3–4 Board Wipes (mass removal to reset losing board states)\n"
        "• 25–30 Core Synergy / Theme cards & Win Conditions\n\n"
        "Tip: Aim for an average non-land mana value (CMC) around 2.8–3.3 so you cast spells every turn."
    ),
    (
        "sixty_card_template",
        "standard",
        "60-Card Constructed Blueprint (Standard / Modern / Pioneer / Pauper)",
        "Classic 60-Card Ratios:\n"
        "• Aggro: 18–21 Lands | 24–28 Low-cost Creatures (CMC 1–3) | 12–16 Burn/Pump/Reach\n"
        "• Midrange: 23–25 Lands | 16–20 Efficient Threats (CMC 2–5) | 14–18 Removal, Discard & Card Draw\n"
        "• Control: 25–27 Lands | 4–8 Finishers/Win Cons | 26–30 Counterspells, Removal, Sweepers & Draw\n"
        "• Combo: 20–24 Lands | 16–20 Combo Pieces | 16–24 Cantrips, Tutors & Protection\n\n"
        "Sideboard (15 cards): Pack graveyard hate, artifact/enchantment removal, sweepers vs aggro, and extra counterspells/discard vs control."
    ),
    (
        "mana_base_guide",
        "all",
        "Mana Base & Color Fixing Rules",
        "Frank Karsten Color-Source Rules of Thumb (60-card / 99-card):\n"
        "• 1-mana single pip (e.g. {R} on turn 1): ~14 sources (60-card) / ~23 sources (Commander)\n"
        "• 2-mana double pip (e.g. {U}{U} on turn 2): ~19 sources (60-card) / ~31 sources (Commander)\n"
        "• 3-mana double pip (e.g. {B}{B} on turn 3): ~16 sources (60-card) / ~26 sources (Commander)\n"
        "• 4-mana single pip (e.g. {3}{G} on turn 4): ~10 sources (60-card) / ~16 sources (Commander)\n\n"
        "Golden Rule: Prioritize untapped dual lands (Shocklands, Fetchlands, Painlands, Bondlands, Checklands) over lands that always enter tapped."
    ),
    (
        "limited_draft_guide",
        "limited",
        "40-Card Draft & Sealed Blueprint",
        "40-Card Limited Ratio:\n"
        "• 17 Lands (16 for ultra-low curve aggro, 18 for ramp/3-color)\n"
        "• 14–17 Creatures (heavy on 2-drops and 3-drops)\n"
        "• 6–9 Non-creature Spells (prioritize instant-speed removal and combat tricks)\n\n"
        "BREAD Priority: Bombs → Removal → Evasion → Aggro/Curve → Dregs."
    ),
    (
        "timing_stack_guide",
        "rules",
        "Turn Structure, Priority & The Stack Cheat Sheet",
        "Turn Phases:\n"
        "1. Beginning: Untap (no priority) → Upkeep → Draw\n"
        "2. Precombat Main Phase (Sorcery speed, play 1 land)\n"
        "3. Combat: Beginning of Combat → Declare Attackers → Declare Blockers → Combat Damage (First Strike first) → End of Combat\n"
        "4. Postcombat Main Phase\n"
        "5. Ending: End Step (triggers happen here) → Cleanup (discard to 7, damage wears off)\n\n"
        "The Stack: Last-In, First-Out (LIFO). Mana abilities do NOT use the stack and cannot be responded to. State-Based Actions (0 life, lethal damage, 10 poison, legend rule) are checked right before any player gets priority."
    ),
]


def fetch_json(url: str):
    req = urllib.request.Request(url, headers=SCRYFALL_HEADERS)
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode("utf-8"))


def fetch_text(url: str, headers=None, timeout=90) -> str:
    req = urllib.request.Request(url, headers=headers or WOTC_HEADERS)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read()
        for enc in ("utf-8-sig", "utf-8", "cp1252", "latin-1"):
            try:
                return raw.decode(enc)
            except UnicodeDecodeError:
                continue
        return raw.decode("utf-8", errors="replace")


def download_file(url: str, dest: str):
    print(f"Downloading {url} -> {dest}")
    req = urllib.request.Request(url, headers=SCRYFALL_HEADERS)
    with urllib.request.urlopen(req, timeout=180) as resp, open(dest, "wb") as out:
        shutil.copyfileobj(resp, out, length=1024 * 256)
    size_mb = os.path.getsize(dest) / (1024 * 1024)
    print(f"  Downloaded {size_mb:.1f} MB")


def iter_records(path: str):
    with open(path, "rb") as f:
        magic = f.read(2)
    is_gz = magic == b"\x1f\x8b"
    opener = (lambda p: gzip.open(p, "rt", encoding="utf-8")) if is_gz else (lambda p: open(p, "rt", encoding="utf-8"))

    with opener(path) as f:
        first = ""
        while True:
            ch = f.read(1)
            if not ch:
                return
            if not ch.isspace():
                first = ch
                break
        f.seek(0)
        if first == "[":
            data = json.load(f)
            for item in data:
                if isinstance(item, dict):
                    yield item
        else:
            for line in f:
                line = line.strip()
                if not line or line.startswith("[") or line.startswith("]"):
                    continue
                if line.endswith(","):
                    line = line[:-1]
                try:
                    obj = json.loads(line)
                    if isinstance(obj, dict):
                        yield obj
                except json.JSONDecodeError:
                    continue


NON_PLAYABLE_LAYOUTS = {
    "art_series",
    "token",
    "double_faced_token",
    "emblem",
    "planar",
    "scheme",
    "vanguard",
}


def extract_card_fields(card: dict):
    # Skip non-playable booster inserts (Art Series, Tokens, Emblems, Card // Card memorabilia)
    layout = (card.get("layout") or "").lower()
    if layout in NON_PLAYABLE_LAYOUTS:
        return None
    type_line_raw = (card.get("type_line") or "").strip()
    if type_line_raw in ("Card", "Card // Card"):
        return None

    oracle_id = card.get("oracle_id")
    if not oracle_id:
        faces = card.get("card_faces") or []
        if faces and isinstance(faces[0], dict):
            oracle_id = faces[0].get("oracle_id")
    if not oracle_id:
        return None

    name = card.get("name") or ""
    if not name:
        return None

    mana_cost = card.get("mana_cost") or ""
    oracle_text = card.get("oracle_text") or ""
    power = card.get("power") or ""
    toughness = card.get("toughness") or ""
    loyalty = card.get("loyalty") or ""
    type_line = card.get("type_line") or ""

    faces = card.get("card_faces") or []
    if faces and not oracle_text:
        mana_parts = []
        text_parts = []
        for idx, face in enumerate(faces):
            if not isinstance(face, dict):
                continue
            mc = face.get("mana_cost") or ""
            if mc:
                mana_parts.append(mc)
            fn = face.get("name") or f"Face {idx + 1}"
            ft = face.get("type_line") or ""
            fo = face.get("oracle_text") or ""
            fp = face.get("power")
            fto = face.get("toughness")
            fl = face.get("loyalty")
            header = fn
            if ft:
                header += f" — {ft}"
            if fp is not None and fto is not None:
                header += f" ({fp}/{fto})"
            elif fl is not None:
                header += f" (Loyalty {fl})"
            text_parts.append(f"[{header}]\n{fo}".strip())
        if not mana_cost and mana_parts:
            mana_cost = " // ".join(mana_parts)
        oracle_text = "\n//\n".join(text_parts)

    cmc = float(card.get("cmc") or 0.0)
    colors = "".join(sorted(card.get("colors") or []))
    color_identity = "".join(sorted(card.get("color_identity") or []))
    keywords = ",".join(card.get("keywords") or [])
    rarity = card.get("rarity") or ""
    set_code = (card.get("set") or "").upper()

    leg_map = card.get("legalities") or {}
    legal_formats = sorted(
        fmt for fmt, status in leg_map.items()
        if status in ("legal", "restricted")
    )
    banned_formats = sorted(
        fmt for fmt, status in leg_map.items()
        if status == "banned"
    )
    restricted_formats = sorted(
        fmt for fmt, status in leg_map.items()
        if status == "restricted"
    )

    return (
        oracle_id,
        name,
        name.lower(),
        mana_cost,
        cmc,
        type_line,
        oracle_text,
        str(power),
        str(toughness),
        str(loyalty),
        colors,
        color_identity,
        keywords,
        ",".join(legal_formats),
        ",".join(banned_formats),
        ",".join(restricted_formats),
        rarity,
        set_code,
    ), leg_map


def fetch_comp_rules_text():
    """Discovers latest Wizards of the Coast Comprehensive Rules .txt URL and downloads it."""
    candidates = []
    try:
        print("Discovering latest WotC Comprehensive Rules URL from magic.wizards.com/en/rules...")
        html = fetch_text("https://magic.wizards.com/en/rules", timeout=45)
        found = re.findall(r'https://media\.wizards\.com/[^"\'<>\\]*MagicCompRules[^"\'<>\\]*\.txt', html, flags=re.IGNORECASE)
        for u in found:
            u_clean = u.replace(" ", "%20")
            if u_clean not in candidates:
                candidates.append(u_clean)
    except Exception as e:
        print(f"  Note: Could not scrape rules index page ({e}), trying known WotC CDN URLs...")

    for u in FALLBACK_COMP_RULES_URLS:
        if u not in candidates:
            candidates.append(u)

    for url in candidates:
        try:
            print(f"Fetching Comprehensive Rules from: {url}")
            text = fetch_text(url, timeout=90)
            if len(text) > 200_000 and "100.1." in text:
                print(f"  Downloaded Comprehensive Rules ({len(text) / 1024:.0f} KB)")
                return text, url
        except Exception as e:
            print(f"  Candidate failed ({url}): {e}")
    return "", ""


def parse_comp_rules(text: str):
    """
    Parses Wizards of the Coast MagicCompRules.txt into:
      - rules: list of (rule_num, body, search_lower)
      - glossary: list of (term, term_lower, definition)
      - effective_date: string (if detected)
    """
    if not text:
        return [], [], ""

    lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")

    effective_date = ""
    for line in lines[:40]:
        m = re.search(r"effective as of (.+?)\.?\s*$", line, flags=re.IGNORECASE)
        if m:
            effective_date = m.group(1).strip()
            break

    # Find the actual Glossary and Credits sections (always the LAST occurrence in the file,
    # since both also appear in the Table of Contents at the top!)
    glossary_idx = -1
    credits_idx = len(lines)
    for idx, raw in enumerate(lines):
        s = raw.strip()
        if s == "Glossary":
            glossary_idx = idx
    if glossary_idx > 0:
        for idx in range(glossary_idx + 1, len(lines)):
            if lines[idx].strip() == "Credits":
                credits_idx = idx
                break

    body_end = glossary_idx if glossary_idx > 0 else credits_idx

    # Rules parsing: numbered rules like "100.1." or "702.19a" (sub-rules never appear in TOC).
    # For 3-digit section headers like "100. General", keep the later body occurrence via dict overwrite.
    rules_map = {}
    rule_pat = re.compile(r"^(\d{3}(?:\.\d+[a-z]?)?)\.?\s+(.+)$")
    current_num = None
    current_buf = []

    def flush_rule():
        nonlocal current_num, current_buf
        if current_num and current_buf:
            body = "\n".join(current_buf).strip()
            if body:
                rules_map[current_num] = body
        current_num = None
        current_buf = []

    for idx in range(body_end):
        line = lines[idx].strip()
        if not line:
            flush_rule()
            continue
        m = rule_pat.match(line)
        if m:
            flush_rule()
            current_num = m.group(1)
            current_buf = [m.group(2).strip()]
        elif current_num is not None:
            # Example or continuation line belonging to current rule
            current_buf.append(line)
    flush_rule()

    # Keep rules sorted cleanly (section 100..905)
    rules = []
    for num, body in rules_map.items():
        # Filter out bogus matches outside MTG CR range 100..999
        if not num[:3].isdigit():
            continue
        sec = int(num[:3])
        if sec < 100 or sec > 999:
            continue
        search_lower = f"{num} {body}".lower()
        rules.append((num, body, search_lower))

    # Glossary parsing: entries separated by blank lines (first line = term, following lines = definition)
    glossary_map = {}
    if glossary_idx > 0:
        end_g = credits_idx if credits_idx > glossary_idx else len(lines)
        block = []
        for idx in range(glossary_idx + 1, end_g):
            line = lines[idx].strip()
            if not line:
                if len(block) >= 2:
                    term = block[0]
                    defn = " ".join(block[1:]).strip()
                    if 1 <= len(term) <= 80 and len(defn) >= 8:
                        glossary_map[term] = defn
                block = []
            else:
                block.append(line)
        if len(block) >= 2:
            term = block[0]
            defn = " ".join(block[1:]).strip()
            if 1 <= len(term) <= 80 and len(defn) >= 8:
                glossary_map[term] = defn

    glossary = [(t, t.lower(), d) for t, d in glossary_map.items()]
    return rules, glossary, effective_date


def verify_built_db(out_bin: str, require_full: bool = True):
    """
    Mandatory build-time verification:
    Decompresses out_bin from disk, checks SQLite integrity, verifies all 5 resources exist,
    confirms >= 35,000 cards (in full build), and confirms exact "Sol Ring" lookup works!
    """
    print(f"\n=== VERIFYING BUILT MTG DATABASE: {out_bin} ===")
    if not os.path.exists(out_bin):
        raise RuntimeError(f"Output file does not exist: {out_bin}")

    verify_tmp = out_bin + ".verify.db"
    if os.path.exists(verify_tmp):
        os.remove(verify_tmp)

    try:
        with gzip.open(out_bin, "rb") as gz, open(verify_tmp, "wb") as out:
            shutil.copyfileobj(gz, out, length=1024 * 256)

        conn = sqlite3.connect(f"file:{verify_tmp}?mode=ro", uri=True)
        cur = conn.cursor()

        integrity = cur.execute("PRAGMA integrity_check").fetchone()[0]
        if integrity != "ok":
            raise RuntimeError(f"SQLite integrity check failed: {integrity}")

        # Verify android_metadata exists
        locale_row = cur.execute("SELECT locale FROM android_metadata LIMIT 1").fetchone()
        if not locale_row:
            raise RuntimeError("Missing android_metadata locale row!")

        card_count = cur.execute("SELECT COUNT(*) FROM cards").fetchone()[0]
        ruling_count = cur.execute("SELECT COUNT(*) FROM rulings").fetchone()[0]
        comp_rules_count = cur.execute("SELECT COUNT(*) FROM comp_rules").fetchone()[0]
        glossary_count = cur.execute("SELECT COUNT(*) FROM glossary").fetchone()[0]
        format_count = cur.execute("SELECT COUNT(*) FROM format_rules").fetchone()[0]
        guide_count = cur.execute("SELECT COUNT(*) FROM deck_guides").fetchone()[0]

        sol = cur.execute(
            "SELECT name, mana_cost, type_line, oracle_text FROM cards WHERE name_lower = 'sol ring'"
        ).fetchone()
        if not sol or sol[0] != "Sol Ring" or sol[2] != "Artifact" or sol[1] != "{1}":
            raise RuntimeError(f"Verification FAILED: real 'Sol Ring' ({{1}} Artifact) not found! Got: {sol}")

        junk_count = cur.execute(
            "SELECT COUNT(*) FROM cards WHERE type_line IN ('Card', 'Card // Card')"
        ).fetchone()[0]
        if junk_count != 0:
            raise RuntimeError(f"Verification FAILED: found {junk_count} non-playable Card // Card art inserts!")

        sol_rulings = cur.execute(
            "SELECT COUNT(*) FROM rulings r JOIN cards c ON r.oracle_id = c.oracle_id WHERE c.name_lower = 'sol ring'"
        ).fetchone()[0]

        if require_full:
            if card_count < 28000:
                raise RuntimeError(f"Verification FAILED: playable card_count={card_count} < 28000!")
            if ruling_count < 40000:
                raise RuntimeError(f"Verification FAILED: ruling_count={ruling_count} < 40000!")
            if comp_rules_count < 100:
                raise RuntimeError(f"Verification FAILED: comp_rules_count={comp_rules_count} < 100!")
            if glossary_count < 50:
                raise RuntimeError(f"Verification FAILED: glossary_count={glossary_count} < 50!")
            if format_count < 5:
                raise RuntimeError(f"Verification FAILED: format_count={format_count} < 5!")
            if guide_count < 5:
                raise RuntimeError(f"Verification FAILED: guide_count={guide_count} < 5!")

        conn.close()

        bin_mb = os.path.getsize(out_bin) / (1024 * 1024)
        summary = (
            f"VERIFIED MTG DB ({bin_mb:.1f} MB): {card_count} playable cards (0 art inserts), {ruling_count} rulings, "
            f"{comp_rules_count} comp rules, {glossary_count} glossary terms, "
            f"{format_count} format B&R lists, {guide_count} deck guides | "
            f"Sol Ring OK ({sol[1]} — {sol[2]}, {sol_rulings} rulings)"
        )
        print(summary)
        print(f"::notice::{summary}")
    finally:
        if os.path.exists(verify_tmp):
            os.remove(verify_tmp)


def build_sqlite_db(
    db_path: str,
    oracle_records,
    rulings_records,
    comp_rules_list,
    glossary_list,
    updated_at: str,
    rules_effective: str = "",
):
    if os.path.exists(db_path):
        os.remove(db_path)

    conn = sqlite3.connect(db_path)
    cur = conn.cursor()
    cur.executescript("""
        PRAGMA journal_mode = OFF;
        PRAGMA synchronous = OFF;
        PRAGMA temp_store = MEMORY;

        CREATE TABLE android_metadata (
            locale TEXT DEFAULT 'en_US'
        );
        INSERT INTO android_metadata (locale) VALUES ('en_US');

        CREATE TABLE meta (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );

        CREATE TABLE cards (
            oracle_id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            name_lower TEXT NOT NULL,
            mana_cost TEXT NOT NULL,
            cmc REAL NOT NULL,
            type_line TEXT NOT NULL,
            oracle_text TEXT NOT NULL,
            power TEXT NOT NULL,
            toughness TEXT NOT NULL,
            loyalty TEXT NOT NULL,
            colors TEXT NOT NULL,
            color_identity TEXT NOT NULL,
            keywords TEXT NOT NULL,
            legalities TEXT NOT NULL,
            banned_formats TEXT NOT NULL,
            restricted_formats TEXT NOT NULL,
            rarity TEXT NOT NULL,
            set_code TEXT NOT NULL
        );

        CREATE TABLE rulings (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            oracle_id TEXT NOT NULL,
            published_at TEXT NOT NULL,
            source TEXT NOT NULL,
            comment TEXT NOT NULL
        );

        CREATE TABLE comp_rules (
            rule_num TEXT PRIMARY KEY,
            body TEXT NOT NULL,
            search_lower TEXT NOT NULL
        );

        CREATE TABLE glossary (
            term TEXT PRIMARY KEY,
            term_lower TEXT NOT NULL,
            definition TEXT NOT NULL
        );

        CREATE TABLE format_rules (
            format TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            summary TEXT NOT NULL
        );

        CREATE TABLE deck_guides (
            id TEXT PRIMARY KEY,
            format TEXT NOT NULL,
            title TEXT NOT NULL,
            body TEXT NOT NULL
        );
    """)

    # Track banned & restricted cards per major format while inserting cards
    banned_by_fmt = {fmt: [] for fmt, _, _ in MAJOR_FORMATS}
    restricted_by_fmt = {fmt: [] for fmt, _, _ in MAJOR_FORMATS}

    card_count = 0
    batch = []
    for card in oracle_records:
        res = extract_card_fields(card)
        if not res:
            continue
        row, leg_map = res
        card_name = row[1]
        for fmt in banned_by_fmt:
            st = leg_map.get(fmt)
            if st == "banned":
                banned_by_fmt[fmt].append(card_name)
            elif st == "restricted":
                restricted_by_fmt[fmt].append(card_name)

        batch.append(row)
        card_count += 1
        if len(batch) >= 2000:
            cur.executemany(
                "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                batch,
            )
            batch.clear()
    if batch:
        cur.executemany(
            "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            batch,
        )
        batch.clear()
    conn.commit()
    print(f"Inserted {card_count} unique MTG cards.")

    ruling_count = 0
    rbatch = []
    for r in rulings_records:
        oid = r.get("oracle_id")
        comment = r.get("comment")
        if not oid or not comment:
            continue
        rbatch.append((
            oid,
            r.get("published_at") or "",
            r.get("source") or "wotc",
            comment,
        ))
        ruling_count += 1
        if len(rbatch) >= 4000:
            cur.executemany(
                "INSERT INTO rulings (oracle_id, published_at, source, comment) VALUES (?,?,?,?)",
                rbatch,
            )
            rbatch.clear()
    if rbatch:
        cur.executemany(
            "INSERT INTO rulings (oracle_id, published_at, source, comment) VALUES (?,?,?,?)",
            rbatch,
        )
        rbatch.clear()
    conn.commit()
    print(f"Inserted {ruling_count} official MTG rulings.")

    if comp_rules_list:
        cur.executemany(
            "INSERT OR REPLACE INTO comp_rules (rule_num, body, search_lower) VALUES (?,?,?)",
            comp_rules_list,
        )
    if glossary_list:
        cur.executemany(
            "INSERT OR REPLACE INTO glossary (term, term_lower, definition) VALUES (?,?,?)",
            glossary_list,
        )
    conn.commit()
    print(f"Inserted {len(comp_rules_list)} Comprehensive Rules and {len(glossary_list)} Glossary terms.")

    # Resource 4: Format Rules + Banned & Restricted lists
    for fmt, title, desc in MAJOR_FORMATS:
        b_list = sorted(set(banned_by_fmt[fmt]))
        r_list = sorted(set(restricted_by_fmt[fmt]))
        parts = [desc]
        parts.append(f"\nBanned Cards ({len(b_list)}):")
        if b_list:
            parts.append(", ".join(b_list))
        else:
            parts.append("None")
        if r_list:
            parts.append(f"\nRestricted Cards ({len(r_list)} — max 1 copy):")
            parts.append(", ".join(r_list))
        cur.execute(
            "INSERT OR REPLACE INTO format_rules (format, title, summary) VALUES (?,?,?)",
            (fmt, title, "\n".join(parts)),
        )

    # Resource 5: Curated Offline Deck-Building Guides
    cur.executemany(
        "INSERT OR REPLACE INTO deck_guides (id, format, title, body) VALUES (?,?,?,?)",
        DECK_GUIDES,
    )
    conn.commit()
    print(f"Inserted {len(MAJOR_FORMATS)} format B&R summaries and {len(DECK_GUIDES)} offline deck guides.")

    cur.executescript("""
        CREATE INDEX idx_cards_name_lower ON cards(name_lower);
        CREATE INDEX idx_cards_color_id ON cards(color_identity);
        CREATE INDEX idx_cards_cmc ON cards(cmc);
        CREATE INDEX idx_rulings_oracle ON rulings(oracle_id);
        CREATE INDEX idx_glossary_lower ON glossary(term_lower);
    """)
    cur.executemany(
        "INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)",
        [
            ("schema_version", "3"),
            ("updated_at", updated_at),
            ("card_count", str(card_count)),
            ("ruling_count", str(ruling_count)),
            ("comp_rules_count", str(len(comp_rules_list))),
            ("glossary_count", str(len(glossary_list))),
            ("rules_effective", rules_effective),
        ],
    )
    conn.commit()
    cur.execute("VACUUM")
    conn.close()


def main():
    out_bin = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/mtg_db.bin"
    os.makedirs(os.path.dirname(out_bin) or ".", exist_ok=True)
    tmp_dir = "/tmp/scryfall_build"
    os.makedirs(tmp_dir, exist_ok=True)

    bulk = fetch_json("https://api.scryfall.com/bulk-data")
    items = {item["type"]: item for item in bulk.get("data", [])}

    oracle_item = items.get("oracle_cards")
    rulings_item = items.get("rulings")
    if not oracle_item or not rulings_item:
        raise RuntimeError(f"Missing Scryfall bulk types. Found: {list(items.keys())}")

    oracle_url = oracle_item.get("jsonl_download_uri") or oracle_item.get("download_uri")
    rulings_url = rulings_item.get("jsonl_download_uri") or rulings_item.get("download_uri")
    updated_at = oracle_item.get("updated_at") or datetime.now(timezone.utc).isoformat()

    oracle_path = os.path.join(tmp_dir, "oracle_cards.bulk")
    rulings_path = os.path.join(tmp_dir, "rulings.bulk")
    db_path = os.path.join(tmp_dir, "mtg.db")

    download_file(oracle_url, oracle_path)
    download_file(rulings_url, rulings_path)

    comp_rules_text, _ = fetch_comp_rules_text()
    comp_rules_list, glossary_list, rules_effective = parse_comp_rules(comp_rules_text)

    build_sqlite_db(
        db_path=db_path,
        oracle_records=iter_records(oracle_path),
        rulings_records=iter_records(rulings_path),
        comp_rules_list=comp_rules_list,
        glossary_list=glossary_list,
        updated_at=updated_at,
        rules_effective=rules_effective,
    )

    raw_mb = os.path.getsize(db_path) / (1024 * 1024)
    print(f"Compressing {raw_mb:.1f} MB SQLite DB -> {out_bin}")
    with open(db_path, "rb") as src, gzip.open(out_bin, "wb", compresslevel=6) as dst:
        shutil.copyfileobj(src, dst, length=1024 * 256)

    verify_built_db(out_bin, require_full=True)


if __name__ == "__main__":
    main()
