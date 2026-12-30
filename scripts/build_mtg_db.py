#!/usr/bin/env python3
"""
Downloads Scryfall official Bulk Data (oracle_cards + rulings) and builds a
compact, indexed, gzipped SQLite database for Tlamatini Android (app/src/main/assets/mtg.db.gz).
Supports both Scryfall's JSONL (.jsonl.gz) and legacy JSON array bulk formats.
"""
import gzip
import io
import json
import os
import shutil
import sqlite3
import sys
import urllib.request
from datetime import datetime, timezone

HEADERS = {
    "User-Agent": "TlamatiniAndroid/2.0 (Offline MTG Builder)",
    "Accept": "application/json",
}


def fetch_json(url: str):
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read().decode("utf-8"))


def download_file(url: str, dest: str):
    print(f"Downloading {url} -> {dest}")
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=180) as resp, open(dest, "wb") as out:
        shutil.copyfileobj(resp, out, length=1024 * 256)
    size_mb = os.path.getsize(dest) / (1024 * 1024)
    print(f"  Downloaded {size_mb:.1f} MB")


def iter_records(path: str):
    # Detect gzip magic bytes (1f 8b)
    with open(path, "rb") as f:
        magic = f.read(2)
    is_gz = magic == b"\x1f\x8b"
    opener = (lambda p: gzip.open(p, "rt", encoding="utf-8")) if is_gz else (lambda p: open(p, "rt", encoding="utf-8"))

    with opener(path) as f:
        # Peek first non-whitespace char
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
            # Legacy JSON array
            data = json.load(f)
            for item in data:
                if isinstance(item, dict):
                    yield item
        else:
            # JSON Lines (.jsonl / .jsonl.gz)
            for line in f:
                line = line.strip()
                if not line:
                    continue
                if line.startswith("[") or line.startswith("]"):
                    continue
                if line.endswith(","):
                    line = line[:-1]
                try:
                    obj = json.loads(line)
                    if isinstance(obj, dict):
                        yield obj
                except json.JSONDecodeError:
                    continue


def extract_card_fields(card: dict):
    oracle_id = card.get("oracle_id")
    if not oracle_id:
        # Multi-face tokens/cards sometimes put oracle_id on card_faces[0]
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

    # Combine multi-face card text cleanly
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

    # Compact legality string: comma-separated list of legal formats
    leg_map = card.get("legalities") or {}
    legal_formats = sorted(
        fmt for fmt, status in leg_map.items()
        if status in ("legal", "restricted")
    )
    legalities = ",".join(legal_formats)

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
        legalities,
        rarity,
        set_code,
    )


def main():
    out_gz = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/mtg.db.gz"
    os.makedirs(os.path.dirname(out_gz), exist_ok=True)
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

    if os.path.exists(db_path):
        os.remove(db_path)

    conn = sqlite3.connect(db_path)
    cur = conn.cursor()
    cur.executescript("""
        PRAGMA journal_mode = OFF;
        PRAGMA synchronous = OFF;
        PRAGMA temp_store = MEMORY;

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
    """)

    card_count = 0
    batch = []
    for card in iter_records(oracle_path):
        row = extract_card_fields(card)
        if not row:
            continue
        batch.append(row)
        card_count += 1
        if len(batch) >= 2000:
            cur.executemany(
                "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                batch,
            )
            batch.clear()
    if batch:
        cur.executemany(
            "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            batch,
        )
        batch.clear()
    conn.commit()
    print(f"Inserted {card_count} unique MTG cards.")

    ruling_count = 0
    rbatch = []
    for r in iter_records(rulings_path):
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

    cur.executescript("""
        CREATE INDEX idx_cards_name_lower ON cards(name_lower);
        CREATE INDEX idx_cards_color_id ON cards(color_identity);
        CREATE INDEX idx_cards_cmc ON cards(cmc);
        CREATE INDEX idx_rulings_oracle ON rulings(oracle_id);
    """)
    cur.executemany(
        "INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)",
        [
            ("updated_at", updated_at),
            ("card_count", str(card_count)),
            ("ruling_count", str(ruling_count)),
        ],
    )
    conn.commit()
    cur.execute("VACUUM")
    conn.close()

    raw_mb = os.path.getsize(db_path) / (1024 * 1024)
    print(f"Compressing {raw_mb:.1f} MB SQLite DB -> {out_gz}")
    with open(db_path, "rb") as src, gzip.open(out_gz, "wb", compresslevel=6) as dst:
        shutil.copyfileobj(src, dst, length=1024 * 256)
    gz_mb = os.path.getsize(out_gz) / (1024 * 1024)
    print(f"Done! Compressed MTG DB: {gz_mb:.1f} MB ({card_count} cards, {ruling_count} rulings)")


if __name__ == "__main__":
    main()
