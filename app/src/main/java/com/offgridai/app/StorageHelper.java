package com.offgridai.app;

import android.content.Context;
import android.os.Environment;

import java.io.File;

/**
 * Resolves the best writable storage directory for large read-only assets (model.gguf and mtg.db).
 * Prefers app-scoped external / SD storage (Android/data/com.offgridai.app/files/) so internal
 * /data storage stays free on low-storage tablets and uninstalling automatically removes these files.
 * Falls back cleanly to internal getFilesDir() if external storage is not mounted.
 *
 * NOTE: Private security prefs, PIN hash, encryption keys, chats, memory, and decks NEVER use this;
 * they always remain in private internal storage.
 */
public final class StorageHelper {

    private StorageHelper() { }

    public static File getLargeDataDir(Context context) {
        Context app = context.getApplicationContext();
        try {
            if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
                File ext = app.getExternalFilesDir(null);
                if (ext != null && (ext.exists() || ext.mkdirs()) && ext.canWrite()) {
                    return ext;
                }
            }
        } catch (Exception ignored) {
        }
        return app.getFilesDir();
    }

    public static void cleanupOldInternalFile(Context context, String fileName, File activeFile) {
        if (activeFile == null || fileName == null) return;
        try {
            File internalDir = context.getApplicationContext().getFilesDir();
            File activeParent = activeFile.getParentFile();
            if (activeParent != null && !activeParent.getCanonicalPath().equals(internalDir.getCanonicalPath())) {
                File oldCopy = new File(internalDir, fileName);
                if (oldCopy.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    oldCopy.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }
}
