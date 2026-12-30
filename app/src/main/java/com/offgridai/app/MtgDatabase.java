package com.offgridai.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Offline verified Magic: The Gathering Oracle Cards & Official Rulings database.
 * - Preloaded from assets/mtg.db.gz (zero internet required on first install).
 * - Optional manual one-tap online updater via Scryfall official Bulk Data API (streaming, <5 MB RAM).
 * - Strict anti-hallucination: only returns real verified records from SQLite.
 */
public class MtgDatabase {

    public static class Card {
        public String oracleId;
        public String name;
        public String manaCost;
        public double cmc;
        public String typeLine;
        public String oracleText;
        public String power;
        public String toughness;
        public String loyalty;
        public String colors;
        public String colorIdentity;
        public String keywords;
        public String legalities;
        public String rarity;
        public String setCode;

        public String statsString() {
            if (power != null && power.length() > 0 && toughness != null && toughness.length() > 0) {
                return power + "/" + toughness;
            }
            if (loyalty != null && loyalty.length() > 0) {
                return "Loyalty " + loyalty;
            }
            return "";
        }

        public String formatCardSummary(List<Ruling> rulings) {
            StringBuilder sb = new StringBuilder();
            sb.append("[VERIFIED • Scryfall Local DB]\n");
            sb.append(name);
            if (manaCost != null && manaCost.length() > 0) {
                sb.append("  ").append(manaCost);
            }
            sb.append("\n").append(typeLine);
            String st = statsString();
            if (st.length() > 0) {
                sb.append(" (").append(st).append(")");
            }
            if (rarity != null && rarity.length() > 0) {
                sb.append(" • ").append(rarity);
            }
            if (oracleText != null && oracleText.length() > 0) {
                sb.append("\n\n").append(oracleText);
            }
            if (legalities != null && legalities.length() > 0) {
                sb.append("\n\nLegal: ").append(legalities.replace(",", ", "));
            }
            if (rulings != null && !rulings.isEmpty()) {
                sb.append("\n\nOfficial Rulings (").append(rulings.size()).append("):");
                int max = Math.min(rulings.size(), 6);
                for (int i = 0; i < max; i++) {
                    Ruling r = rulings.get(i);
                    sb.append("\n• [").append(r.publishedAt).append("] ").append(r.comment);
                }
                if (rulings.size() > max) {
                    sb.append("\n(+").append(rulings.size() - max).append(" more in MTG tab)");
                }
            }
            return sb.toString();
        }
    }

    public static class Ruling {
        public String publishedAt;
        public String source;
        public String comment;
    }

    public static class DbStats {
        public int cardCount;
        public int rulingCount;
        public String updatedAt;
    }

    public interface UpdateProgress {
        void onProgress(String status);
    }

    private static final String ASSET_GZ = "mtg.db.gz";
    private static final String DB_NAME = "mtg.db";
    private static final String USER_AGENT = "TlamatiniAndroid/2.0 (Offline MTG Companion)";

    private final Context context;
    private final File dbFile;
    private SQLiteDatabase db;

    public MtgDatabase(Context context) {
        this.context = context.getApplicationContext();
        this.dbFile = new File(this.context.getFilesDir(), DB_NAME);
    }

    public synchronized boolean ensureReady() {
        if (db != null && db.isOpen()) {
            return true;
        }
        if (!dbFile.exists() || dbFile.length() < 65536) {
            if (!extractBundledDb()) {
                return false;
            }
        }
        try {
            db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public synchronized boolean isReady() {
        return db != null && db.isOpen();
    }

    public synchronized void close() {
        if (db != null) {
            try { db.close(); } catch (Exception ignored) { }
            db = null;
        }
    }

    private boolean extractBundledDb() {
        File tmp = new File(context.getFilesDir(), "mtg_extract.tmp");
        try {
            InputStream raw = context.getAssets().open(ASSET_GZ);
            GZIPInputStream gis = new GZIPInputStream(new BufferedInputStream(raw), 32768);
            FileOutputStream fos = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            int n;
            while ((n = gis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
            fos.flush();
            fos.close();
            gis.close();
            if (dbFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dbFile.delete();
            }
            return tmp.renameTo(dbFile);
        } catch (Exception e) {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            return false;
        }
    }

    public synchronized DbStats getStats() {
        DbStats stats = new DbStats();
        stats.updatedAt = "Not loaded";
        if (!ensureReady()) return stats;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT key, value FROM meta", null);
            while (c.moveToNext()) {
                String k = c.getString(0);
                String v = c.getString(1);
                if ("card_count".equals(k)) stats.cardCount = Integer.parseInt(v);
                else if ("ruling_count".equals(k)) stats.rulingCount = Integer.parseInt(v);
                else if ("updated_at".equals(k)) stats.updatedAt = v.length() >= 10 ? v.substring(0, 10) : v;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return stats;
    }

    public synchronized Card findExactByName(String name) {
        if (name == null || name.trim().length() == 0 || !ensureReady()) return null;
        String lower = name.trim().toLowerCase(Locale.US);
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT oracle_id,name,mana_cost,cmc,type_line,oracle_text,power,toughness,loyalty," +
                            "colors,color_identity,keywords,legalities,rarity,set_code " +
                            "FROM cards WHERE name_lower = ? OR name_lower LIKE ? LIMIT 1",
                    new String[]{lower, lower + " // %"}
            );
            if (c.moveToFirst()) {
                return readCard(c);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public synchronized List<Card> searchCards(String query, String formatFilter, String colorFilter, int limit) {
        List<Card> out = new ArrayList<>();
        if (!ensureReady()) return out;

        StringBuilder sql = new StringBuilder(
                "SELECT oracle_id,name,mana_cost,cmc,type_line,oracle_text,power,toughness,loyalty," +
                        "colors,color_identity,keywords,legalities,rarity,set_code FROM cards WHERE 1=1"
        );
        List<String> args = new ArrayList<>();

        String q = (query == null) ? "" : query.trim().toLowerCase(Locale.US);
        if (q.length() > 0) {
            sql.append(" AND (name_lower LIKE ? OR LOWER(type_line) LIKE ? OR LOWER(oracle_text) LIKE ?)");
            String like = "%" + q + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }

        if (formatFilter != null && formatFilter.length() > 0 && !"all".equalsIgnoreCase(formatFilter)) {
            sql.append(" AND (',' || legalities || ',') LIKE ?");
            args.add("%," + formatFilter.toLowerCase(Locale.US) + ",%");
        }

        if (colorFilter != null && colorFilter.length() > 0 && !"ALL".equalsIgnoreCase(colorFilter)) {
            if ("C".equalsIgnoreCase(colorFilter)) {
                sql.append(" AND color_identity = ''");
            } else {
                // Keep cards whose color identity is a subset of selected colors
                String allowed = colorFilter.toUpperCase(Locale.US);
                for (char col : new char[]{'W', 'U', 'B', 'R', 'G'}) {
                    if (allowed.indexOf(col) < 0) {
                        sql.append(" AND color_identity NOT LIKE '%").append(col).append("%'");
                    }
                }
            }
        }

        if (q.length() > 0) {
            sql.append(" ORDER BY CASE WHEN name_lower = ? THEN 0 WHEN name_lower LIKE ? THEN 1 ELSE 2 END, cmc ASC, name ASC");
            args.add(q);
            args.add(q + "%");
        } else {
            sql.append(" ORDER BY name ASC");
        }
        sql.append(" LIMIT ").append(Math.max(1, Math.min(100, limit)));

        Cursor c = null;
        try {
            c = db.rawQuery(sql.toString(), args.toArray(new String[0]));
            while (c.moveToNext()) {
                out.add(readCard(c));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized List<Ruling> getRulings(String oracleId) {
        List<Ruling> list = new ArrayList<>();
        if (oracleId == null || !ensureReady()) return list;
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT published_at, source, comment FROM rulings WHERE oracle_id = ? ORDER BY published_at DESC",
                    new String[]{oracleId}
            );
            while (c.moveToNext()) {
                Ruling r = new Ruling();
                r.publishedAt = c.getString(0);
                r.source = c.getString(1);
                r.comment = c.getString(2);
                list.add(r);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return list;
    }

    /**
     * Suggests REAL verified cards from the local database for deck building by format, color identity, and role.
     */
    public synchronized List<Card> suggestCardsForDeck(String format, String colorIdentity, String role, int limit) {
        List<Card> out = new ArrayList<>();
        if (!ensureReady()) return out;

        StringBuilder sql = new StringBuilder(
                "SELECT oracle_id,name,mana_cost,cmc,type_line,oracle_text,power,toughness,loyalty," +
                        "colors,color_identity,keywords,legalities,rarity,set_code FROM cards WHERE 1=1"
        );
        List<String> args = new ArrayList<>();

        if (format != null && format.length() > 0 && !"all".equalsIgnoreCase(format)) {
            sql.append(" AND (',' || legalities || ',') LIKE ?");
            args.add("%," + format.toLowerCase(Locale.US) + ",%");
        }

        if (colorIdentity != null && colorIdentity.length() > 0) {
            String allowed = colorIdentity.toUpperCase(Locale.US);
            for (char col : new char[]{'W', 'U', 'B', 'R', 'G'}) {
                if (allowed.indexOf(col) < 0) {
                    sql.append(" AND color_identity NOT LIKE '%").append(col).append("%'");
                }
            }
        }

        String r = (role == null) ? "all" : role.toLowerCase(Locale.US);
        if ("lands".equals(r)) {
            sql.append(" AND LOWER(type_line) LIKE '%land%' AND LOWER(oracle_text) LIKE '%add %'");
        } else if ("ramp".equals(r)) {
            sql.append(" AND LOWER(type_line) NOT LIKE '%land%' AND cmc <= 3 AND (LOWER(oracle_text) LIKE '%add {%' OR LOWER(oracle_text) LIKE '%search your library for a%land%')");
        } else if ("removal".equals(r)) {
            sql.append(" AND cmc <= 4 AND (LOWER(oracle_text) LIKE '%destroy target%' OR LOWER(oracle_text) LIKE '%exile target%')");
        } else if ("draw".equals(r)) {
            sql.append(" AND cmc <= 4 AND (LOWER(oracle_text) LIKE '%draw a card%' OR LOWER(oracle_text) LIKE '%draw two cards%' OR LOWER(oracle_text) LIKE '%draw cards%')");
        } else if ("counter".equals(r)) {
            sql.append(" AND cmc <= 3 AND LOWER(oracle_text) LIKE '%counter target%'");
        } else if ("wipe".equals(r)) {
            sql.append(" AND (LOWER(oracle_text) LIKE '%destroy all%' OR LOWER(oracle_text) LIKE '%exile all%')");
        } else if ("creatures".equals(r)) {
            sql.append(" AND LOWER(type_line) LIKE '%creature%' AND cmc >= 1 AND cmc <= 5");
        }

        sql.append(" ORDER BY cmc ASC, CASE rarity WHEN 'rare' THEN 0 WHEN 'mythic' THEN 1 WHEN 'uncommon' THEN 2 ELSE 3 END, name ASC");
        sql.append(" LIMIT ").append(Math.max(5, Math.min(50, limit)));

        Cursor c = null;
        try {
            c = db.rawQuery(sql.toString(), args.toArray(new String[0]));
            while (c.moveToNext()) {
                out.add(readCard(c));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    /**
     * Detects whether a user's chat prompt is asking about MTG cards/rulings/decks.
     */
    public static boolean looksLikeMtgQuery(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase(Locale.US);
        String[] cues = new String[]{
                "mtg", "magic the gathering", "magic:", "ruling", "rulings", "oracle text",
                "mana", "commander", "edh", "planeswalker", "enchantment", "sorcery", "instant",
                "graveyard", "battlefield", "exile", "trample", "lifelink", "deathtouch",
                "counterspell", "counter ", "tap ", "untap", "deck", "mazo", "carta ",
                "regla ", "reglas ", "hechizo", "criatura", "encantamiento", "artefacto",
                "cementerio", "exiliar", "[[", "card "
        };
        for (String cue : cues) {
            if (lower.contains(cue)) return true;
        }
        return false;
    }

    /**
     * Finds verified cards mentioned inside a chat prompt using:
     *  1) [[Card Name]] or "Card Name" explicit markers
     *  2) N-gram phrase lookup (up to 5 words) against the indexed name_lower column
     */
    public synchronized List<Card> findCardsInPrompt(String prompt) {
        List<Card> found = new ArrayList<>();
        if (prompt == null || !ensureReady()) return found;
        Set<String> seenIds = new HashSet<>();

        // 1. Explicit [[Card]] or "Card" mentions
        Pattern quoted = Pattern.compile("\\[\\[([^\\]]{2,60})\\]\\]|\"([^\"]{2,60})\"");
        Matcher m = quoted.matcher(prompt);
        while (m.find()) {
            String cand = m.group(1) != null ? m.group(1) : m.group(2);
            Card card = findExactByName(cand);
            if (card != null && seenIds.add(card.oracleId)) {
                found.add(card);
            }
        }

        // 2. N-gram scan (4 down to 2 words, then single Title-Case/long words)
        String cleaned = prompt.replaceAll("[?!.;:()\\[\\]\"]", " ").trim();
        String[] rawWords = cleaned.split("\\s+");
        Set<String> stopWords = new HashSet<>(Arrays.asList(
                "what", "does", "do", "how", "work", "works", "can", "i", "the", "a", "an",
                "is", "are", "about", "explain", "card", "ruling", "rulings", "mtg", "magic",
                "build", "deck", "for", "with", "in", "on", "of", "to", "my", "me", "tell",
                "que", "hace", "como", "funciona", "carta", "regla", "reglas", "mazo", "para",
                "con", "en", "de", "el", "la", "los", "las", "un", "una", "explica", "explicar"
        ));

        for (int n = Math.min(5, rawWords.length); n >= 1; n--) {
            for (int i = 0; i + n <= rawWords.length; i++) {
                StringBuilder phrase = new StringBuilder();
                boolean allStop = true;
                for (int j = 0; j < n; j++) {
                    String w = rawWords[i + j];
                    if (j > 0) phrase.append(' ');
                    phrase.append(w);
                    if (!stopWords.contains(w.toLowerCase(Locale.US))) {
                        allStop = false;
                    }
                }
                if (allStop) continue;
                String p = phrase.toString().trim();
                if (n == 1 && p.length() < 5) continue;
                Card card = findExactByName(p);
                if (card != null && seenIds.add(card.oracleId)) {
                    found.add(card);
                    if (found.size() >= 3) return found;
                }
            }
        }
        return found;
    }

    /**
     * Online Scryfall Bulk Data updater (ONLY invoked when the user explicitly taps Update MTG DB).
     * Streams gzipped JSONL line-by-line so RAM stays below ~5 MB even on 1 GB RAM devices.
     */
    public boolean updateFromScryfallOnline(UpdateProgress cb) {
        File tmpDbFile = new File(context.getFilesDir(), "mtg_update_tmp.db");
        SQLiteDatabase tmpDb = null;
        try {
            notifyProgress(cb, "Connecting to Scryfall API...");
            String bulkMetaJson = fetchSmallText("https://api.scryfall.com/bulk-data");
            JSONObject root = new JSONObject(bulkMetaJson);
            JSONArray data = root.getJSONArray("data");

            String oracleUrl = null;
            String rulingsUrl = null;
            String updatedAt = "";
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                String type = item.optString("type", "");
                String uri = item.optString("jsonl_download_uri", "");
                if (uri.length() == 0) uri = item.optString("download_uri", "");
                if ("oracle_cards".equals(type)) {
                    oracleUrl = uri;
                    updatedAt = item.optString("updated_at", "");
                } else if ("rulings".equals(type)) {
                    rulingsUrl = uri;
                }
            }
            if (oracleUrl == null || rulingsUrl == null) {
                notifyProgress(cb, "Error: Scryfall bulk URLs not found.");
                return false;
            }

            if (tmpDbFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpDbFile.delete();
            }
            tmpDb = SQLiteDatabase.openOrCreateDatabase(tmpDbFile, null);
            tmpDb.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE cards (" +
                    "oracle_id TEXT PRIMARY KEY, name TEXT NOT NULL, name_lower TEXT NOT NULL," +
                    "mana_cost TEXT NOT NULL, cmc REAL NOT NULL, type_line TEXT NOT NULL," +
                    "oracle_text TEXT NOT NULL, power TEXT NOT NULL, toughness TEXT NOT NULL," +
                    "loyalty TEXT NOT NULL, colors TEXT NOT NULL, color_identity TEXT NOT NULL," +
                    "keywords TEXT NOT NULL, legalities TEXT NOT NULL, rarity TEXT NOT NULL," +
                    "set_code TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE rulings (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, oracle_id TEXT NOT NULL," +
                    "published_at TEXT NOT NULL, source TEXT NOT NULL, comment TEXT NOT NULL)");

            notifyProgress(cb, "Downloading & indexing Oracle Cards...");
            int cardCount = streamInsertCards(tmpDb, oracleUrl, cb);

            notifyProgress(cb, "Downloading & indexing Official Rulings...");
            int rulingCount = streamInsertRulings(tmpDb, rulingsUrl, cb);

            notifyProgress(cb, "Building search indexes...");
            tmpDb.execSQL("CREATE INDEX idx_cards_name_lower ON cards(name_lower)");
            tmpDb.execSQL("CREATE INDEX idx_cards_color_id ON cards(color_identity)");
            tmpDb.execSQL("CREATE INDEX idx_cards_cmc ON cards(cmc)");
            tmpDb.execSQL("CREATE INDEX idx_rulings_oracle ON rulings(oracle_id)");

            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('updated_at', ?)", new Object[]{updatedAt});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('card_count', ?)", new Object[]{String.valueOf(cardCount)});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('ruling_count', ?)", new Object[]{String.valueOf(rulingCount)});
            tmpDb.close();
            tmpDb = null;

            // Atomically swap into active DB
            synchronized (this) {
                close();
                if (dbFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dbFile.delete();
                }
                if (!tmpDbFile.renameTo(dbFile)) {
                    return false;
                }
                ensureReady();
            }
            notifyProgress(cb, "Updated: " + cardCount + " cards, " + rulingCount + " rulings.");
            return true;
        } catch (Exception e) {
            notifyProgress(cb, "Update error: " + e.getMessage());
            if (tmpDb != null) {
                try { tmpDb.close(); } catch (Exception ignored) { }
            }
            if (tmpDbFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpDbFile.delete();
            }
            return false;
        }
    }

    private int streamInsertCards(SQLiteDatabase target, String urlStr, UpdateProgress cb) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        InputStream in = wrapGzipIfNeeded(conn.getInputStream());
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 32768);
        SQLiteStatement stmt = target.compileStatement(
                "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
        );

        int count = 0;
        target.beginTransaction();
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.length() < 10 || line.equals("[") || line.equals("]")) continue;
                if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
                if (!line.startsWith("{")) continue;

                JSONObject card = new JSONObject(line);
                String oracleId = card.optString("oracle_id", "");
                if (oracleId.length() == 0) {
                    JSONArray faces = card.optJSONArray("card_faces");
                    if (faces != null && faces.length() > 0) {
                        oracleId = faces.getJSONObject(0).optString("oracle_id", "");
                    }
                }
                String name = card.optString("name", "");
                if (oracleId.length() == 0 || name.length() == 0) continue;

                String manaCost = card.optString("mana_cost", "");
                String oracleText = card.optString("oracle_text", "");
                String typeLine = card.optString("type_line", "");
                String power = card.optString("power", "");
                String toughness = card.optString("toughness", "");
                String loyalty = card.optString("loyalty", "");

                if (oracleText.length() == 0 && card.has("card_faces")) {
                    JSONArray faces = card.optJSONArray("card_faces");
                    if (faces != null) {
                        StringBuilder mcSb = new StringBuilder();
                        StringBuilder otSb = new StringBuilder();
                        for (int i = 0; i < faces.length(); i++) {
                            JSONObject f = faces.getJSONObject(i);
                            String fmc = f.optString("mana_cost", "");
                            if (fmc.length() > 0) {
                                if (mcSb.length() > 0) mcSb.append(" // ");
                                mcSb.append(fmc);
                            }
                            if (otSb.length() > 0) otSb.append("\n//\n");
                            otSb.append("[").append(f.optString("name", ""));
                            String ft = f.optString("type_line", "");
                            if (ft.length() > 0) otSb.append(" — ").append(ft);
                            otSb.append("]\n").append(f.optString("oracle_text", ""));
                        }
                        if (manaCost.length() == 0) manaCost = mcSb.toString();
                        oracleText = otSb.toString();
                    }
                }

                String colors = joinSortedArray(card.optJSONArray("colors"), "");
                String colorId = joinSortedArray(card.optJSONArray("color_identity"), "");
                String keywords = joinArray(card.optJSONArray("keywords"), ",");
                String legalities = extractLegalFormats(card.optJSONObject("legalities"));

                stmt.clearBindings();
                stmt.bindString(1, oracleId);
                stmt.bindString(2, name);
                stmt.bindString(3, name.toLowerCase(Locale.US));
                stmt.bindString(4, manaCost);
                stmt.bindDouble(5, card.optDouble("cmc", 0.0));
                stmt.bindString(6, typeLine);
                stmt.bindString(7, oracleText);
                stmt.bindString(8, power);
                stmt.bindString(9, toughness);
                stmt.bindString(10, loyalty);
                stmt.bindString(11, colors);
                stmt.bindString(12, colorId);
                stmt.bindString(13, keywords);
                stmt.bindString(14, legalities);
                stmt.bindString(15, card.optString("rarity", ""));
                stmt.bindString(16, card.optString("set", "").toUpperCase(Locale.US));
                stmt.executeInsert();

                count++;
                if (count % 4000 == 0) {
                    notifyProgress(cb, "Indexed " + count + " cards...");
                }
            }
            target.setTransactionSuccessful();
        } finally {
            target.endTransaction();
            stmt.close();
            reader.close();
            conn.disconnect();
        }
        return count;
    }

    private int streamInsertRulings(SQLiteDatabase target, String urlStr, UpdateProgress cb) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        InputStream in = wrapGzipIfNeeded(conn.getInputStream());
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 32768);
        SQLiteStatement stmt = target.compileStatement(
                "INSERT INTO rulings (oracle_id, published_at, source, comment) VALUES (?,?,?,?)"
        );

        int count = 0;
        target.beginTransaction();
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.length() < 10 || line.equals("[") || line.equals("]")) continue;
                if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
                if (!line.startsWith("{")) continue;

                JSONObject r = new JSONObject(line);
                String oid = r.optString("oracle_id", "");
                String comment = r.optString("comment", "");
                if (oid.length() == 0 || comment.length() == 0) continue;

                stmt.clearBindings();
                stmt.bindString(1, oid);
                stmt.bindString(2, r.optString("published_at", ""));
                stmt.bindString(3, r.optString("source", "wotc"));
                stmt.bindString(4, comment);
                stmt.executeInsert();

                count++;
                if (count % 8000 == 0) {
                    notifyProgress(cb, "Indexed " + count + " rulings...");
                }
            }
            target.setTransactionSuccessful();
        } finally {
            target.endTransaction();
            stmt.close();
            reader.close();
            conn.disconnect();
        }
        return count;
    }

    private static HttpURLConnection openConnection(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/json");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(120000);
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private static String fetchSmallText(String urlStr) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static InputStream wrapGzipIfNeeded(InputStream raw) throws Exception {
        PushbackInputStream pb = new PushbackInputStream(new BufferedInputStream(raw, 32768), 2);
        byte[] header = new byte[2];
        int n = pb.read(header);
        if (n > 0) pb.unread(header, 0, n);
        if (n == 2 && (header[0] & 0xFF) == 0x1F && (header[1] & 0xFF) == 0x8B) {
            return new GZIPInputStream(pb, 32768);
        }
        return pb;
    }

    private static String joinSortedArray(JSONArray arr, String sep) {
        if (arr == null || arr.length() == 0) return "";
        List<String> items = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            items.add(arr.optString(i, ""));
        }
        Collections.sort(items);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String joinArray(JSONArray arr, String sep) {
        if (arr == null || arr.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(arr.optString(i, ""));
        }
        return sb.toString();
    }

    private static String extractLegalFormats(JSONObject leg) {
        if (leg == null) return "";
        List<String> formats = new ArrayList<>();
        java.util.Iterator<String> it = leg.keys();
        while (it.hasNext()) {
            String k = it.next();
            String v = leg.optString(k, "");
            if ("legal".equals(v) || "restricted".equals(v)) {
                formats.add(k);
            }
        }
        Collections.sort(formats);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < formats.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(formats.get(i));
        }
        return sb.toString();
    }

    private static Card readCard(Cursor c) {
        Card card = new Card();
        card.oracleId = c.getString(0);
        card.name = c.getString(1);
        card.manaCost = c.getString(2);
        card.cmc = c.getDouble(3);
        card.typeLine = c.getString(4);
        card.oracleText = c.getString(5);
        card.power = c.getString(6);
        card.toughness = c.getString(7);
        card.loyalty = c.getString(8);
        card.colors = c.getString(9);
        card.colorIdentity = c.getString(10);
        card.keywords = c.getString(11);
        card.legalities = c.getString(12);
        card.rarity = c.getString(13);
        card.setCode = c.getString(14);
        return card;
    }

    private static void notifyProgress(UpdateProgress cb, String msg) {
        if (cb != null) cb.onProgress(msg);
    }
}
