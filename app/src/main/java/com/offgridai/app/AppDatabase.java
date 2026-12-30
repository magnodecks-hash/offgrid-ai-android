package com.offgridai.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local SQLite storage for:
 *  - Multiple AES-256 encrypted chat threads (with pinning & preview support)
 *  - Encrypted long-term cross-chat memory notes
 *  - MTG Decks & card quantities
 *  - Full JSON Backup / Restore
 */
public class AppDatabase extends SQLiteOpenHelper {

    public static class ChatThread {
        public long id;
        public String title;
        public String lastPreview;
        public long updatedAt;
        public boolean pinned;
        public int userMsgCount;
    }

    public static class MemoryNote {
        public long id;
        public String note;
        public long createdAt;
    }

    public static class Deck {
        public long id;
        public String name;
        public String format;
        public String colors;
        public int totalCards;
    }

    public static class DeckEntry {
        public long id;
        public long deckId;
        public String cardName;
        public int qty;
    }

    private static final String DB_NAME = "tlamatini_user.db";
    private static final int DB_VERSION = 2;

    private final SecurityManager sec;

    public AppDatabase(Context context, SecurityManager sec) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
        this.sec = sec;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT NOT NULL," +
                "updated_at INTEGER NOT NULL," +
                "pinned INTEGER NOT NULL DEFAULT 0)");

        db.execSQL("CREATE TABLE messages (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "chat_id INTEGER NOT NULL," +
                "role INTEGER NOT NULL," +
                "content TEXT NOT NULL," +
                "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE memories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "note TEXT NOT NULL," +
                "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE decks (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "format TEXT NOT NULL," +
                "colors TEXT NOT NULL," +
                "updated_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE deck_cards (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "deck_id INTEGER NOT NULL," +
                "card_name TEXT NOT NULL," +
                "qty INTEGER NOT NULL)");

        db.execSQL("CREATE INDEX idx_msg_chat ON messages(chat_id)");
        db.execSQL("CREATE INDEX idx_dc_deck ON deck_cards(deck_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE chats ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0");
            } catch (Exception ignored) { }
        }
    }

    // ==================== CHATS ====================

    public long createChat(String title) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("title", sec.encrypt(title));
        cv.put("updated_at", System.currentTimeMillis());
        cv.put("pinned", 0);
        return db.insert("chats", null, cv);
    }

    public void renameChat(long chatId, String newTitle) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("title", sec.encrypt(newTitle));
        cv.put("updated_at", System.currentTimeMillis());
        db.update("chats", cv, "id = ?", new String[]{String.valueOf(chatId)});
    }

    public void setChatPinned(long chatId, boolean pinned) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("pinned", pinned ? 1 : 0);
        db.update("chats", cv, "id = ?", new String[]{String.valueOf(chatId)});
    }

    public void deleteChat(long chatId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("messages", "chat_id = ?", new String[]{String.valueOf(chatId)});
        db.delete("chats", "id = ?", new String[]{String.valueOf(chatId)});
    }

    public void deleteAllChats() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("messages", null, null);
        db.delete("chats", null, null);
    }

    public int countUserMessages(long chatId) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT COUNT(*) FROM messages WHERE chat_id = ? AND role = ?",
                new String[]{String.valueOf(chatId), String.valueOf(ChatMessage.ROLE_USER)}
        );
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    public List<ChatThread> listChats(String searchFilter) {
        List<ChatThread> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String filter = (searchFilter == null) ? "" : searchFilter.trim().toLowerCase(Locale.US);

        Cursor c = db.rawQuery(
                "SELECT id, title, updated_at, pinned FROM chats ORDER BY pinned DESC, updated_at DESC",
                null
        );
        try {
            while (c.moveToNext()) {
                ChatThread t = new ChatThread();
                t.id = c.getLong(0);
                t.title = sec.decrypt(c.getString(1));
                t.updatedAt = c.getLong(2);
                t.pinned = c.getInt(3) == 1;
                t.lastPreview = getLastPreview(db, t.id);
                t.userMsgCount = countUserMessages(t.id);

                if (filter.length() > 0) {
                    boolean matchTitle = t.title.toLowerCase(Locale.US).contains(filter);
                    boolean matchPreview = t.lastPreview.toLowerCase(Locale.US).contains(filter);
                    if (!matchTitle && !matchPreview) continue;
                }
                out.add(t);
            }
        } finally {
            c.close();
        }
        return out;
    }

    private String getLastPreview(SQLiteDatabase db, long chatId) {
        Cursor c = db.rawQuery(
                "SELECT content FROM messages WHERE chat_id = ? ORDER BY id DESC LIMIT 1",
                new String[]{String.valueOf(chatId)}
        );
        try {
            if (c.moveToFirst()) {
                String txt = sec.decrypt(c.getString(0)).replace('\n', ' ').trim();
                return txt.length() > 90 ? txt.substring(0, 90) + "…" : txt;
            }
            return "";
        } finally {
            c.close();
        }
    }

    public long addMessage(long chatId, int role, String content) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("chat_id", chatId);
        cv.put("role", role);
        cv.put("content", sec.encrypt(content));
        cv.put("created_at", now);
        long id = db.insert("messages", null, cv);

        ContentValues touch = new ContentValues();
        touch.put("updated_at", now);
        db.update("chats", touch, "id = ?", new String[]{String.valueOf(chatId)});
        return id;
    }

    public void updateMessage(long msgId, String content) {
        if (msgId <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("content", sec.encrypt(content));
        db.update("messages", cv, "id = ?", new String[]{String.valueOf(msgId)});
    }

    public List<ChatMessage> getMessages(long chatId) {
        List<ChatMessage> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT id, role, content FROM messages WHERE chat_id = ? ORDER BY id ASC",
                new String[]{String.valueOf(chatId)}
        );
        try {
            while (c.moveToNext()) {
                ChatMessage m = new ChatMessage(c.getInt(1), sec.decrypt(c.getString(2)));
                m.id = c.getLong(0);
                out.add(m);
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ==================== LONG-TERM MEMORY ====================

    public long addMemory(String note) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("note", sec.encrypt(note.trim()));
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("memories", null, cv);
    }

    public void deleteMemory(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("memories", "id = ?", new String[]{String.valueOf(id)});
    }

    public List<MemoryNote> listMemories() {
        List<MemoryNote> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT id, note, created_at FROM memories ORDER BY id DESC", null);
        try {
            while (c.moveToNext()) {
                MemoryNote mn = new MemoryNote();
                mn.id = c.getLong(0);
                mn.note = sec.decrypt(c.getString(1));
                mn.createdAt = c.getLong(2);
                out.add(mn);
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ==================== MTG DECKS ====================

    public long createDeck(String name, String format, String colors) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("name", name.trim());
        cv.put("format", format);
        cv.put("colors", colors);
        cv.put("updated_at", System.currentTimeMillis());
        return db.insert("decks", null, cv);
    }

    public void deleteDeck(long deckId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("deck_cards", "deck_id = ?", new String[]{String.valueOf(deckId)});
        db.delete("decks", "id = ?", new String[]{String.valueOf(deckId)});
    }

    public List<Deck> listDecks() {
        List<Deck> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT d.id, d.name, d.format, d.colors, COALESCE(SUM(dc.qty), 0) " +
                        "FROM decks d LEFT JOIN deck_cards dc ON d.id = dc.deck_id " +
                        "GROUP BY d.id ORDER BY d.updated_at DESC",
                null
        );
        try {
            while (c.moveToNext()) {
                Deck d = new Deck();
                d.id = c.getLong(0);
                d.name = c.getString(1);
                d.format = c.getString(2);
                d.colors = c.getString(3);
                d.totalCards = c.getInt(4);
                out.add(d);
            }
        } finally {
            c.close();
        }
        return out;
    }

    public void addCardToDeck(long deckId, String cardName, int deltaQty) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery(
                "SELECT id, qty FROM deck_cards WHERE deck_id = ? AND LOWER(card_name) = LOWER(?)",
                new String[]{String.valueOf(deckId), cardName}
        );
        try {
            if (c.moveToFirst()) {
                long rowId = c.getLong(0);
                int newQty = c.getInt(1) + deltaQty;
                if (newQty <= 0) {
                    db.delete("deck_cards", "id = ?", new String[]{String.valueOf(rowId)});
                } else {
                    ContentValues cv = new ContentValues();
                    cv.put("qty", newQty);
                    db.update("deck_cards", cv, "id = ?", new String[]{String.valueOf(rowId)});
                }
            } else if (deltaQty > 0) {
                ContentValues cv = new ContentValues();
                cv.put("deck_id", deckId);
                cv.put("card_name", cardName);
                cv.put("qty", deltaQty);
                db.insert("deck_cards", null, cv);
            }
            ContentValues touch = new ContentValues();
            touch.put("updated_at", System.currentTimeMillis());
            db.update("decks", touch, "id = ?", new String[]{String.valueOf(deckId)});
        } finally {
            c.close();
        }
    }

    public List<DeckEntry> getDeckCards(long deckId) {
        List<DeckEntry> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT id, deck_id, card_name, qty FROM deck_cards WHERE deck_id = ? ORDER BY card_name ASC",
                new String[]{String.valueOf(deckId)}
        );
        try {
            while (c.moveToNext()) {
                DeckEntry e = new DeckEntry();
                e.id = c.getLong(0);
                e.deckId = c.getLong(1);
                e.cardName = c.getString(2);
                e.qty = c.getInt(3);
                out.add(e);
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ==================== BACKUP & RESTORE ====================

    public String exportBackupJson() throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "Tlamatini");
        root.put("version", 2);
        root.put("exported_at", System.currentTimeMillis());

        JSONArray chatsArr = new JSONArray();
        for (ChatThread t : listChats("")) {
            JSONObject cObj = new JSONObject();
            cObj.put("title", t.title);
            cObj.put("pinned", t.pinned);
            cObj.put("updated_at", t.updatedAt);
            JSONArray mArr = new JSONArray();
            for (ChatMessage m : getMessages(t.id)) {
                JSONObject mObj = new JSONObject();
                mObj.put("role", m.role);
                mObj.put("text", m.text);
                mArr.put(mObj);
            }
            cObj.put("messages", mArr);
            chatsArr.put(cObj);
        }
        root.put("chats", chatsArr);

        JSONArray memArr = new JSONArray();
        for (MemoryNote mn : listMemories()) {
            memArr.put(mn.note);
        }
        root.put("memories", memArr);

        JSONArray decksArr = new JSONArray();
        for (Deck d : listDecks()) {
            JSONObject dObj = new JSONObject();
            dObj.put("name", d.name);
            dObj.put("format", d.format);
            dObj.put("colors", d.colors);
            JSONArray cardsArr = new JSONArray();
            for (DeckEntry e : getDeckCards(d.id)) {
                JSONObject eObj = new JSONObject();
                eObj.put("name", e.cardName);
                eObj.put("qty", e.qty);
                cardsArr.put(eObj);
            }
            dObj.put("cards", cardsArr);
            decksArr.put(dObj);
        }
        root.put("decks", decksArr);

        return root.toString(2);
    }

    public int importBackupJson(String jsonText) throws Exception {
        JSONObject root = new JSONObject(jsonText);
        int imported = 0;

        JSONArray chatsArr = root.optJSONArray("chats");
        if (chatsArr != null) {
            for (int i = 0; i < chatsArr.length(); i++) {
                JSONObject cObj = chatsArr.getJSONObject(i);
                long cid = createChat(cObj.optString("title", "Restored Chat"));
                if (cObj.optBoolean("pinned", false)) {
                    setChatPinned(cid, true);
                }
                JSONArray mArr = cObj.optJSONArray("messages");
                if (mArr != null) {
                    for (int j = 0; j < mArr.length(); j++) {
                        JSONObject mObj = mArr.getJSONObject(j);
                        addMessage(cid, mObj.optInt("role", 1), mObj.optString("text", ""));
                    }
                }
                imported++;
            }
        }

        JSONArray memArr = root.optJSONArray("memories");
        if (memArr != null) {
            for (int i = 0; i < memArr.length(); i++) {
                String note = memArr.optString(i, "").trim();
                if (note.length() > 0) {
                    addMemory(note);
                    imported++;
                }
            }
        }

        JSONArray decksArr = root.optJSONArray("decks");
        if (decksArr != null) {
            for (int i = 0; i < decksArr.length(); i++) {
                JSONObject dObj = decksArr.getJSONObject(i);
                long did = createDeck(
                        dObj.optString("name", "Restored Deck"),
                        dObj.optString("format", "commander"),
                        dObj.optString("colors", "WUBRG")
                );
                JSONArray cardsArr = dObj.optJSONArray("cards");
                if (cardsArr != null) {
                    for (int j = 0; j < cardsArr.length(); j++) {
                        JSONObject eObj = cardsArr.getJSONObject(j);
                        addCardToDeck(did, eObj.optString("name", ""), eObj.optInt("qty", 1));
                    }
                }
                imported++;
            }
        }
        return imported;
    }
}
