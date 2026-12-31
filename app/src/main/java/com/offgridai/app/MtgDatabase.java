package com.offgridai.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;

/**
 * Offline verified Magic: The Gathering 5-Resource Database:
 *  1. Scryfall Oracle Cards (35,000+ cards with legalities, banned & restricted formats)
 *  2. Scryfall Official Rulings
 *  3. Wizards of the Coast Official Comprehensive Rules & Glossary
 *  4. Official Format Rules + Banned & Restricted Summaries
 *  5. Curated Offline Deck-Building Guides
 *
 * - Preloaded from assets/mtg_db.bin (zero internet required on first install).
 * - Opens with OPEN_READONLY | NO_LOCALIZED_COLLATORS so Android 4.0–15+ never throws
 *   SQLiteReadOnlyDatabaseException on prebuilt SQLite files.
 * - Optional manual online updater via Scryfall Bulk Data API (streaming, <5 MB RAM)
 *   that preserves Comprehensive Rules, Glossary, and Deck Guides while refreshing cards,
 *   rulings, and Format B&R lists.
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
        public String bannedFormats;
        public String restrictedFormats;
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
            if (bannedFormats != null && bannedFormats.length() > 0) {
                sb.append("\nBanned: ").append(bannedFormats.replace(",", ", "));
            }
            if (restrictedFormats != null && restrictedFormats.length() > 0) {
                sb.append("\nRestricted: ").append(restrictedFormats.replace(",", ", "));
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

    public static class CompRule {
        public String ruleNum;
        public String body;
    }

    public static class GlossaryEntry {
        public String term;
        public String definition;
    }

    public static class FormatRule {
        public String format;
        public String title;
        public String summary;
    }

    public static class DeckGuide {
        public String id;
        public String format;
        public String title;
        public String body;
    }

    public static class DbStats {
        public int cardCount;
        public int rulingCount;
        public int compRulesCount;
        public int glossaryCount;
        public String updatedAt;
        public String rulesEffective;
    }

    public interface UpdateProgress {
        void onProgress(String status);
    }

    private static final String ASSET_BIN = "mtg_db.bin";
    private static final String ASSET_LEGACY = "mtg.db.gz";
    private static final String DB_NAME = "mtg.db";
    private static final String PREFS_META = "tlamatini_mtg_meta";
    private static final String KEY_EXTRACTED_VER = "extracted_version_code";
    private static final String KEY_MANUAL_UPDATE = "manual_updated_at";
    private static final String USER_AGENT = "TlamatiniAndroid/2.2 (Offline MTG Companion)";

    private static final String CARD_SELECT_V2 =
            "SELECT oracle_id,name,mana_cost,cmc,type_line,oracle_text,power,toughness,loyalty," +
                    "colors,color_identity,keywords,legalities,banned_formats,restricted_formats,rarity,set_code ";

    private final Context context;
    private final File dbFile;
    private final SharedPreferences metaPrefs;
    private SQLiteDatabase db;
    private String lastError = "";

    public MtgDatabase(Context context) {
        this.context = context.getApplicationContext();
        this.dbFile = new File(StorageHelper.getLargeDataDir(this.context), DB_NAME);
        this.metaPrefs = this.context.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE);
    }

    public synchronized String getLastError() {
        return lastError == null ? "" : lastError;
    }

    private int getAppVersionCode() {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 5;
        }
    }

    private boolean needsBundledExtract() {
        if (!dbFile.exists() || dbFile.length() < 65536) {
            return true;
        }
        int currentVer = getAppVersionCode();
        int extractedVer = metaPrefs.getInt(KEY_EXTRACTED_VER, 0);
        if (extractedVer < currentVer) {
            // If user manually updated a v3 playable-only DB already, keep it; otherwise upgrade from bundled asset!
            String manualAt = metaPrefs.getString(KEY_MANUAL_UPDATE, "");
            if (manualAt.length() == 0 || !hasV3Schema(dbFile)) {
                return true;
            }
            metaPrefs.edit().putInt(KEY_EXTRACTED_VER, currentVer).apply();
        }
        return false;
    }

    private boolean hasV3Schema(File f) {
        SQLiteDatabase test = null;
        Cursor c = null;
        try {
            test = SQLiteDatabase.openDatabase(
                    f.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            c = test.rawQuery("SELECT value FROM meta WHERE key = 'schema_version'", null);
            if (c.moveToFirst()) {
                return "3".equals(c.getString(0));
            }
            return false;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) { }
            if (test != null) try { test.close(); } catch (Exception ignored) { }
        }
    }

    public synchronized boolean ensureReady() {
        if (db != null && db.isOpen()) {
            return true;
        }
        lastError = "";
        if (needsBundledExtract()) {
            if (!extractBundledDb()) {
                return false;
            }
        }
        if (openDbReadOnly()) {
            return true;
        }
        // Self-heal once: delete corrupted/stale file and re-extract bundled DB
        if (dbFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dbFile.delete();
        }
        if (!extractBundledDb()) {
            return false;
        }
        return openDbReadOnly();
    }

    private boolean openDbReadOnly() {
        try {
            db = SQLiteDatabase.openDatabase(
                    dbFile.getAbsolutePath(),
                    null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS
            );
            lastError = "";
            return true;
        } catch (Exception e) {
            lastError = "DB open failed: " + e.getMessage();
            db = null;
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
        File tmp = new File(dbFile.getParentFile(), "mtg_extract.tmp");
        InputStream raw = null;
        GZIPInputStream gis = null;
        FileOutputStream fos = null;
        try {
            try {
                raw = context.getAssets().open(ASSET_BIN);
            } catch (Exception e1) {
                raw = context.getAssets().open(ASSET_LEGACY);
            }
            gis = new GZIPInputStream(new BufferedInputStream(raw, 32768), 32768);
            fos = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            int n;
            while ((n = gis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
            fos.flush();
            fos.close();
            fos = null;
            gis.close();
            gis = null;
            if (dbFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dbFile.delete();
            }
            if (!tmp.renameTo(dbFile)) {
                lastError = "Could not move extracted MTG DB into place.";
                return false;
            }
            StorageHelper.cleanupOldInternalFile(context, DB_NAME, dbFile);
            metaPrefs.edit()
                    .putInt(KEY_EXTRACTED_VER, getAppVersionCode())
                    .remove(KEY_MANUAL_UPDATE)
                    .apply();
            lastError = "";
            return true;
        } catch (Exception e) {
            lastError = "Extract failed: " + e.getMessage();
            if (fos != null) try { fos.close(); } catch (Exception ignored) { }
            if (gis != null) try { gis.close(); } catch (Exception ignored) { }
            if (raw != null) try { raw.close(); } catch (Exception ignored) { }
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
        stats.rulesEffective = "";
        if (!ensureReady()) return stats;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT key, value FROM meta", null);
            while (c.moveToNext()) {
                String k = c.getString(0);
                String v = c.getString(1);
                if ("card_count".equals(k)) stats.cardCount = parseIntSafe(v);
                else if ("ruling_count".equals(k)) stats.rulingCount = parseIntSafe(v);
                else if ("comp_rules_count".equals(k)) stats.compRulesCount = parseIntSafe(v);
                else if ("glossary_count".equals(k)) stats.glossaryCount = parseIntSafe(v);
                else if ("updated_at".equals(k)) stats.updatedAt = v.length() >= 10 ? v.substring(0, 10) : v;
                else if ("rules_effective".equals(k)) stats.rulesEffective = v;
            }
        } catch (Exception e) {
            lastError = e.getMessage();
        } finally {
            if (c != null) c.close();
        }
        return stats;
    }

    private static int parseIntSafe(String v) {
        try { return Integer.parseInt(v); } catch (Exception e) { return 0; }
    }

    public synchronized Card findExactByName(String name) {
        if (name == null || name.trim().length() == 0 || !ensureReady()) return null;
        String lower = name.trim().toLowerCase(Locale.US);
        Cursor c = null;
        try {
            c = db.rawQuery(
                    CARD_SELECT_V2 + "FROM cards WHERE name_lower = ? OR name_lower LIKE ? " +
                            "ORDER BY CASE WHEN name_lower = ? THEN 0 ELSE 1 END, cmc ASC LIMIT 1",
                    new String[]{lower, lower + " // %", lower}
            );
            if (c.moveToFirst()) {
                return readCard(c);
            }
        } catch (Exception e) {
            lastError = e.getMessage();
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public synchronized List<Card> searchCards(String query, String formatFilter, String colorFilter, int limit) {
        List<Card> out = new ArrayList<>();
        if (!ensureReady()) return out;

        StringBuilder sql = new StringBuilder(CARD_SELECT_V2 + "FROM cards WHERE 1=1");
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
        } catch (Exception e) {
            lastError = e.getMessage();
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

    // ==================== RESOURCES 3, 4 & 5: COMP RULES, GLOSSARY, B&R, GUIDES ====================

    public synchronized List<CompRule> searchCompRules(String query, int limit) {
        List<CompRule> out = new ArrayList<>();
        if (!ensureReady()) return out;
        String q = (query == null) ? "" : query.trim().toLowerCase(Locale.US);
        Cursor c = null;
        try {
            if (q.length() == 0) {
                c = db.rawQuery("SELECT rule_num, body FROM comp_rules ORDER BY rule_num ASC LIMIT " + limit, null);
            } else {
                String like = "%" + q + "%";
                c = db.rawQuery(
                        "SELECT rule_num, body FROM comp_rules WHERE rule_num = ? OR rule_num LIKE ? OR search_lower LIKE ? " +
                                "ORDER BY CASE WHEN rule_num = ? THEN 0 WHEN rule_num LIKE ? THEN 1 ELSE 2 END, rule_num ASC LIMIT " + limit,
                        new String[]{q, q + "%", like, q, q + "%"}
                );
            }
            while (c.moveToNext()) {
                CompRule cr = new CompRule();
                cr.ruleNum = c.getString(0);
                cr.body = c.getString(1);
                out.add(cr);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized List<GlossaryEntry> searchGlossary(String query, int limit) {
        List<GlossaryEntry> out = new ArrayList<>();
        if (!ensureReady()) return out;
        String q = (query == null) ? "" : query.trim().toLowerCase(Locale.US);
        Cursor c = null;
        try {
            if (q.length() == 0) {
                c = db.rawQuery("SELECT term, definition FROM glossary ORDER BY term ASC LIMIT " + limit, null);
            } else {
                String like = "%" + q + "%";
                c = db.rawQuery(
                        "SELECT term, definition FROM glossary WHERE term_lower = ? OR term_lower LIKE ? OR LOWER(definition) LIKE ? " +
                                "ORDER BY CASE WHEN term_lower = ? THEN 0 WHEN term_lower LIKE ? THEN 1 ELSE 2 END, term ASC LIMIT " + limit,
                        new String[]{q, like, like, q, q + "%"}
                );
            }
            while (c.moveToNext()) {
                GlossaryEntry ge = new GlossaryEntry();
                ge.term = c.getString(0);
                ge.definition = c.getString(1);
                out.add(ge);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized List<FormatRule> listFormatRules() {
        List<FormatRule> out = new ArrayList<>();
        if (!ensureReady()) return out;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT format, title, summary FROM format_rules ORDER BY format ASC", null);
            while (c.moveToNext()) {
                FormatRule fr = new FormatRule();
                fr.format = c.getString(0);
                fr.title = c.getString(1);
                fr.summary = c.getString(2);
                out.add(fr);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized FormatRule getFormatRule(String format) {
        if (format == null || !ensureReady()) return null;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT format, title, summary FROM format_rules WHERE format = ? LIMIT 1",
                    new String[]{format.toLowerCase(Locale.US)});
            if (c.moveToFirst()) {
                FormatRule fr = new FormatRule();
                fr.format = c.getString(0);
                fr.title = c.getString(1);
                fr.summary = c.getString(2);
                return fr;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public synchronized List<DeckGuide> listDeckGuides() {
        List<DeckGuide> out = new ArrayList<>();
        if (!ensureReady()) return out;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id, format, title, body FROM deck_guides ORDER BY id ASC", null);
            while (c.moveToNext()) {
                DeckGuide dg = new DeckGuide();
                dg.id = c.getString(0);
                dg.format = c.getString(1);
                dg.title = c.getString(2);
                dg.body = c.getString(3);
                out.add(dg);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    /**
     * Looks up Comprehensive Rules numbers, Glossary keywords/terms, Format B&R info,
     * or Deck-Building Guides relevant to a user's MTG chat prompt.
     */
    public synchronized String findRulesOrGuidesForPrompt(String prompt) {
        return findRulesOrGuidesForPrompt(prompt, false);
    }

    public synchronized String findRulesOrGuidesForPrompt(String prompt, boolean alreadyFoundCard) {
        if (prompt == null || !ensureReady()) return "";
        String lower = prompt.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder();

        // 1. Direct Comprehensive Rule number lookup (e.g. "702.19", "rule 704.5", "116.1")
        Matcher rm = Pattern.compile("\\b(\\d{3}\\.\\d+[a-z]?)\\b").matcher(prompt);
        int ruleHits = 0;
        while (rm.find() && ruleHits < 2) {
            List<CompRule> rules = searchCompRules(rm.group(1), 1);
            if (!rules.isEmpty()) {
                CompRule r = rules.get(0);
                sb.append("[VERIFIED • WotC Comprehensive Rules]\nRule ")
                        .append(r.ruleNum).append(": ").append(r.body).append("\n\n");
                ruleHits++;
            }
        }

        // 2. Format Banlist / Rules lookup
        if (lower.contains("ban") || lower.contains("prohibid") || lower.contains("restricted")
                || lower.contains("format") || lower.contains("formato")) {
            for (String fmt : new String[]{"commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"}) {
                if (lower.contains(fmt) || ("commander".equals(fmt) && lower.contains("edh"))) {
                    FormatRule fr = getFormatRule(fmt);
                    if (fr != null) {
                        String sum = fr.summary.length() > 600 ? fr.summary.substring(0, 600) + "…" : fr.summary;
                        sb.append("[VERIFIED • Format Rules & Banlist]\n")
                                .append(fr.title).append(":\n").append(sum).append("\n\n");
                        break;
                    }
                }
            }
        }

        // 3. Glossary term lookup (ONLY when no specific card was matched, and never on common everyday verbs/nouns!)
        if (sb.length() == 0 && !alreadyFoundCard) {
            String cleaned = lower.replaceAll("[^a-z0-9\\s-]", " ").trim();
            String[] words = cleaned.split("\\s+");
            Set<String> stop = new HashSet<>(Arrays.asList(
                    "what", "does", "do", "how", "work", "works", "mean", "means", "in", "mtg",
                    "magic", "the", "a", "an", "is", "are", "explain", "card", "cards", "rule", "rules",
                    "que", "hace", "como", "funciona", "significa", "regla", "reglas", "en",
                    "play", "cast", "draw", "turn", "time", "control", "cost", "damage", "die", "dies",
                    "discard", "effect", "game", "hand", "land", "life", "mana", "move", "name",
                    "object", "owner", "pay", "phase", "player", "power", "put", "reveal", "sacrifice",
                    "search", "shuffle", "source", "spell", "step", "tap", "target", "text", "type",
                    "win", "lose", "zone", "attack", "block", "choice", "choose", "color", "copy",
                    "counter", "create", "deal", "destroy", "enter", "exile", "fight", "gain", "leave",
                    "look", "permanent", "prevent", "return", "skip", "spend", "untap", "deck", "use"
            ));
            Cursor c = null;
            try {
                int hits = 0;
                for (int n = Math.min(3, words.length); n >= 1 && hits < 1; n--) {
                    for (int i = 0; i + n <= words.length && hits < 1; i++) {
                        StringBuilder ph = new StringBuilder();
                        boolean allStop = true;
                        for (int j = 0; j < n; j++) {
                            if (j > 0) ph.append(' ');
                            ph.append(words[i + j]);
                            if (!stop.contains(words[i + j])) allStop = false;
                        }
                        if (allStop) continue;
                        String term = ph.toString();
                        if (n == 1 && (term.length() < 5 || stop.contains(term))) continue;
                        c = db.rawQuery("SELECT term, definition FROM glossary WHERE term_lower = ? LIMIT 1", new String[]{term});
                        if (c.moveToFirst()) {
                            sb.append("[VERIFIED • WotC Official Glossary]\n")
                                    .append(c.getString(0)).append(": ").append(c.getString(1)).append("\n\n");
                            hits++;
                        }
                        c.close();
                        c = null;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
        }

        // 4. Deck-building guide lookup
        if (sb.length() == 0 && (lower.contains("build a deck") || lower.contains("deck ratio")
                || lower.contains("how many lands") || lower.contains("cuantas tierras")
                || lower.contains("armar un mazo") || lower.contains("construir un mazo")
                || lower.contains("mana base") || lower.contains("commander deck"))) {
            List<DeckGuide> guides = listDeckGuides();
            for (DeckGuide g : guides) {
                if ((lower.contains("commander") || lower.contains("edh")) && "commander".equals(g.format)) {
                    sb.append("[VERIFIED • Offline Deck Guide]\n").append(g.title).append("\n").append(g.body).append("\n\n");
                    break;
                } else if (lower.contains("land") || lower.contains("tierras") || lower.contains("mana")) {
                    if ("mana_base_guide".equals(g.id)) {
                        sb.append("[VERIFIED • Offline Deck Guide]\n").append(g.title).append("\n").append(g.body).append("\n\n");
                        break;
                    }
                } else if ("sixty_card_template".equals(g.id)) {
                    sb.append("[VERIFIED • Offline Deck Guide]\n").append(g.title).append("\n").append(g.body).append("\n\n");
                    break;
                }
            }
        }

        return sb.toString().trim();
    }

    /**
     * Suggests REAL verified cards from the local database for deck building by format, color identity, and role.
     */
    public synchronized List<Card> suggestCardsForDeck(String format, String colorIdentity, String role, int limit) {
        List<Card> out = new ArrayList<>();
        if (!ensureReady()) return out;

        StringBuilder sql = new StringBuilder(CARD_SELECT_V2 + "FROM cards WHERE 1=1");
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

    public static boolean looksLikeMtgQuery(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase(Locale.US);
        String[] cues = new String[]{
                "mtg", "magic the gathering", "magic:", "ruling", "rulings", "oracle text",
                "mana", "commander", "edh", "planeswalker", "enchantment", "sorcery", "instant",
                "graveyard", "battlefield", "exile", "trample", "lifelink", "deathtouch",
                "counterspell", "counter ", "tap ", "untap", "deck", "mazo", "carta ",
                "regla ", "reglas ", "hechizo", "criatura", "encantamiento", "artefacto",
                "cementerio", "exiliar", "[[", "card ", "banlist", "banned in"
        };
        for (String cue : cues) {
            if (lower.contains(cue)) return true;
        }
        return false;
    }

    public synchronized List<Card> findCardsInPrompt(String prompt) {
        List<Card> found = new ArrayList<>();
        if (prompt == null || !ensureReady()) return found;
        Set<String> seenIds = new HashSet<>();

        Pattern quoted = Pattern.compile("\\[\\[([^\\]]{2,60})\\]\\]|\"([^\"]{2,60})\"");
        Matcher m = quoted.matcher(prompt);
        while (m.find()) {
            String cand = m.group(1) != null ? m.group(1) : m.group(2);
            Card card = findExactByName(cand);
            if (card != null && seenIds.add(card.oracleId)) {
                found.add(card);
            }
        }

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
     * Runs safely on a background Service thread:
     *  - Streams gzipped JSONL line-by-line (<5 MB RAM on 1 GB RAM devices)
     *  - Preserves Comprehensive Rules, Glossary, and Deck Guides from the bundled DB
     *  - Refreshes Oracle Cards, Official Rulings, and Format B&R lists
     *  - Atomically swaps DB only after validating >= 10,000 cards were indexed
     */
    public boolean updateFromScryfallOnline(UpdateProgress cb) {
        File tmpDbFile = new File(dbFile.getParentFile(), "mtg_update_tmp.db");
        SQLiteDatabase tmpDb = null;
        try {
            // Snapshot existing rules/glossary/guides before network download
            List<CompRule> existingRules = new ArrayList<>();
            List<GlossaryEntry> existingGlossary = new ArrayList<>();
            List<DeckGuide> existingGuides = new ArrayList<>();
            String existingRulesEffective = "";
            if (ensureReady()) {
                existingRules = loadAllCompRulesForPreserve();
                existingGlossary = loadAllGlossaryForPreserve();
                existingGuides = listDeckGuides();
                existingRulesEffective = getStats().rulesEffective;
            }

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
            tmpDb.execSQL("CREATE TABLE IF NOT EXISTS android_metadata (locale TEXT DEFAULT 'en_US')");
            tmpDb.execSQL("DELETE FROM android_metadata");
            tmpDb.execSQL("INSERT INTO android_metadata VALUES ('en_US')");
            tmpDb.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE cards (" +
                    "oracle_id TEXT PRIMARY KEY, name TEXT NOT NULL, name_lower TEXT NOT NULL," +
                    "mana_cost TEXT NOT NULL, cmc REAL NOT NULL, type_line TEXT NOT NULL," +
                    "oracle_text TEXT NOT NULL, power TEXT NOT NULL, toughness TEXT NOT NULL," +
                    "loyalty TEXT NOT NULL, colors TEXT NOT NULL, color_identity TEXT NOT NULL," +
                    "keywords TEXT NOT NULL, legalities TEXT NOT NULL, banned_formats TEXT NOT NULL," +
                    "restricted_formats TEXT NOT NULL, rarity TEXT NOT NULL, set_code TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE rulings (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, oracle_id TEXT NOT NULL," +
                    "published_at TEXT NOT NULL, source TEXT NOT NULL, comment TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE comp_rules (rule_num TEXT PRIMARY KEY, body TEXT NOT NULL, search_lower TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE glossary (term TEXT PRIMARY KEY, term_lower TEXT NOT NULL, definition TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE format_rules (format TEXT PRIMARY KEY, title TEXT NOT NULL, summary TEXT NOT NULL)");
            tmpDb.execSQL("CREATE TABLE deck_guides (id TEXT PRIMARY KEY, format TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL)");

            notifyProgress(cb, "Downloading & indexing Oracle Cards...");
            Map<String, List<String>> bannedByFmt = new HashMap<>();
            Map<String, List<String>> restrictedByFmt = new HashMap<>();
            String[] majorFmts = new String[]{"commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"};
            for (String f : majorFmts) {
                bannedByFmt.put(f, new ArrayList<String>());
                restrictedByFmt.put(f, new ArrayList<String>());
            }
            int cardCount = streamInsertCards(tmpDb, oracleUrl, bannedByFmt, restrictedByFmt, cb);
            if (cardCount < 10000) {
                notifyProgress(cb, "Update incomplete (" + cardCount + " cards). Keeping previous DB.");
                tmpDb.close();
                tmpDb = null;
                //noinspection ResultOfMethodCallIgnored
                tmpDbFile.delete();
                return false;
            }

            notifyProgress(cb, "Downloading & indexing Official Rulings...");
            int rulingCount = streamInsertRulings(tmpDb, rulingsUrl, cb);

            notifyProgress(cb, "Preserving Rules, Glossary & Banlists...");
            writePreservedResources(tmpDb, existingRules, existingGlossary, existingGuides, bannedByFmt, restrictedByFmt);

            notifyProgress(cb, "Building search indexes...");
            tmpDb.execSQL("CREATE INDEX idx_cards_name_lower ON cards(name_lower)");
            tmpDb.execSQL("CREATE INDEX idx_cards_color_id ON cards(color_identity)");
            tmpDb.execSQL("CREATE INDEX idx_cards_cmc ON cards(cmc)");
            tmpDb.execSQL("CREATE INDEX idx_rulings_oracle ON rulings(oracle_id)");
            tmpDb.execSQL("CREATE INDEX idx_glossary_lower ON glossary(term_lower)");

            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('schema_version', '3')");
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('updated_at', ?)", new Object[]{updatedAt});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('card_count', ?)", new Object[]{String.valueOf(cardCount)});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('ruling_count', ?)", new Object[]{String.valueOf(rulingCount)});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('comp_rules_count', ?)", new Object[]{String.valueOf(existingRules.size())});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('glossary_count', ?)", new Object[]{String.valueOf(existingGlossary.size())});
            tmpDb.execSQL("INSERT OR REPLACE INTO meta VALUES ('rules_effective', ?)", new Object[]{existingRulesEffective});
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
                metaPrefs.edit()
                        .putInt(KEY_EXTRACTED_VER, getAppVersionCode())
                        .putString(KEY_MANUAL_UPDATE, updatedAt)
                        .apply();
                openDbReadOnly();
            }
            notifyProgress(cb, "Updated: " + cardCount + " cards, " + rulingCount + " rulings.");
            return true;
        } catch (Exception e) {
            lastError = "Update error: " + e.getMessage();
            notifyProgress(cb, lastError);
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

    private synchronized List<CompRule> loadAllCompRulesForPreserve() {
        List<CompRule> out = new ArrayList<>();
        if (db == null || !db.isOpen()) return out;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT rule_num, body FROM comp_rules", null);
            while (c.moveToNext()) {
                CompRule cr = new CompRule();
                cr.ruleNum = c.getString(0);
                cr.body = c.getString(1);
                out.add(cr);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    private synchronized List<GlossaryEntry> loadAllGlossaryForPreserve() {
        List<GlossaryEntry> out = new ArrayList<>();
        if (db == null || !db.isOpen()) return out;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT term, definition FROM glossary", null);
            while (c.moveToNext()) {
                GlossaryEntry ge = new GlossaryEntry();
                ge.term = c.getString(0);
                ge.definition = c.getString(1);
                out.add(ge);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    private void writePreservedResources(
            SQLiteDatabase target,
            List<CompRule> rules,
            List<GlossaryEntry> glossary,
            List<DeckGuide> guides,
            Map<String, List<String>> bannedByFmt,
            Map<String, List<String>> restrictedByFmt) {
        target.beginTransaction();
        try {
            SQLiteStatement sRule = target.compileStatement("INSERT OR REPLACE INTO comp_rules (rule_num, body, search_lower) VALUES (?,?,?)");
            for (CompRule r : rules) {
                sRule.clearBindings();
                sRule.bindString(1, r.ruleNum);
                sRule.bindString(2, r.body);
                sRule.bindString(3, (r.ruleNum + " " + r.body).toLowerCase(Locale.US));
                sRule.executeInsert();
            }
            sRule.close();

            SQLiteStatement sGlos = target.compileStatement("INSERT OR REPLACE INTO glossary (term, term_lower, definition) VALUES (?,?,?)");
            for (GlossaryEntry g : glossary) {
                sGlos.clearBindings();
                sGlos.bindString(1, g.term);
                sGlos.bindString(2, g.term.toLowerCase(Locale.US));
                sGlos.bindString(3, g.definition);
                sGlos.executeInsert();
            }
            sGlos.close();

            SQLiteStatement sGuide = target.compileStatement("INSERT OR REPLACE INTO deck_guides (id, format, title, body) VALUES (?,?,?,?)");
            for (DeckGuide dg : guides) {
                sGuide.clearBindings();
                sGuide.bindString(1, dg.id);
                sGuide.bindString(2, dg.format);
                sGuide.bindString(3, dg.title);
                sGuide.bindString(4, dg.body);
                sGuide.executeInsert();
            }
            sGuide.close();

            String[][] fmtMeta = new String[][]{
                    {"commander", "Commander (EDH)", "100-card singleton (1 Commander + 99), 40 life, color identity rule."},
                    {"standard", "Standard", "60-card deck + 15 sideboard, max 4 copies, 20 life."},
                    {"modern", "Modern", "60-card deck + 15 sideboard, max 4 copies, 20 life."},
                    {"pioneer", "Pioneer", "60-card deck + 15 sideboard, max 4 copies, 20 life."},
                    {"pauper", "Pauper", "60-card deck + 15 sideboard, Commons only, 20 life."},
                    {"legacy", "Legacy", "60-card deck + 15 sideboard, Eternal format, 20 life."},
                    {"vintage", "Vintage", "60-card deck + 15 sideboard, Eternal with Restricted list, 20 life."}
            };
            SQLiteStatement sFmt = target.compileStatement("INSERT OR REPLACE INTO format_rules (format, title, summary) VALUES (?,?,?)");
            for (String[] fm : fmtMeta) {
                List<String> bList = bannedByFmt.get(fm[0]);
                List<String> rList = restrictedByFmt.get(fm[0]);
                if (bList != null) Collections.sort(bList);
                if (rList != null) Collections.sort(rList);
                StringBuilder sb = new StringBuilder(fm[2]);
                sb.append("\n\nBanned Cards (").append(bList == null ? 0 : bList.size()).append("):\n");
                sb.append(bList == null || bList.isEmpty() ? "None" : joinStringList(bList, ", "));
                if (rList != null && !rList.isEmpty()) {
                    sb.append("\n\nRestricted Cards (").append(rList.size()).append(" — max 1 copy):\n");
                    sb.append(joinStringList(rList, ", "));
                }
                sFmt.clearBindings();
                sFmt.bindString(1, fm[0]);
                sFmt.bindString(2, fm[1]);
                sFmt.bindString(3, sb.toString());
                sFmt.executeInsert();
            }
            sFmt.close();
            target.setTransactionSuccessful();
        } finally {
            target.endTransaction();
        }
    }

    private int streamInsertCards(
            SQLiteDatabase target,
            String urlStr,
            Map<String, List<String>> bannedByFmt,
            Map<String, List<String>> restrictedByFmt,
            UpdateProgress cb) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        InputStream in = wrapGzipIfNeeded(conn.getInputStream());
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 32768);
        SQLiteStatement stmt = target.compileStatement(
                "INSERT OR REPLACE INTO cards VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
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
                String layout = card.optString("layout", "").toLowerCase(Locale.US);
                if ("art_series".equals(layout) || "token".equals(layout) || "double_faced_token".equals(layout)
                        || "emblem".equals(layout) || "planar".equals(layout)
                        || "scheme".equals(layout) || "vanguard".equals(layout)) {
                    continue;
                }
                String typeLineCheck = card.optString("type_line", "").trim();
                if ("Card".equals(typeLineCheck) || "Card // Card".equals(typeLineCheck)) {
                    continue;
                }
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
                JSONObject legObj = card.optJSONObject("legalities");
                String legalities = extractFormatsByStatus(legObj, true, false, false);
                String banned = extractFormatsByStatus(legObj, false, true, false);
                String restricted = extractFormatsByStatus(legObj, false, false, true);

                if (legObj != null) {
                    for (Map.Entry<String, List<String>> e : bannedByFmt.entrySet()) {
                        String st = legObj.optString(e.getKey(), "");
                        if ("banned".equals(st)) e.getValue().add(name);
                        else if ("restricted".equals(st)) {
                            List<String> rl = restrictedByFmt.get(e.getKey());
                            if (rl != null) rl.add(name);
                        }
                    }
                }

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
                stmt.bindString(15, banned);
                stmt.bindString(16, restricted);
                stmt.bindString(17, card.optString("rarity", ""));
                stmt.bindString(18, card.optString("set", "").toUpperCase(Locale.US));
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
        if (conn instanceof HttpsURLConnection) {
            Tls12SocketFactory.applyIfNeeded((HttpsURLConnection) conn);
        }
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
        return joinStringList(items, sep);
    }

    private static String joinStringList(List<String> items, String sep) {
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

    private static String extractFormatsByStatus(JSONObject leg, boolean wantLegal, boolean wantBanned, boolean wantRestricted) {
        if (leg == null) return "";
        List<String> formats = new ArrayList<>();
        java.util.Iterator<String> it = leg.keys();
        while (it.hasNext()) {
            String k = it.next();
            String v = leg.optString(k, "");
            if (wantLegal && ("legal".equals(v) || "restricted".equals(v))) formats.add(k);
            else if (wantBanned && "banned".equals(v)) formats.add(k);
            else if (wantRestricted && "restricted".equals(v)) formats.add(k);
        }
        Collections.sort(formats);
        return joinStringList(formats, ",");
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
        card.bannedFormats = c.getString(13);
        card.restrictedFormats = c.getString(14);
        card.rarity = c.getString(15);
        card.setCode = c.getString(16);
        return card;
    }

    private static void notifyProgress(UpdateProgress cb, String msg) {
        if (cb != null) cb.onProgress(msg);
    }
}
