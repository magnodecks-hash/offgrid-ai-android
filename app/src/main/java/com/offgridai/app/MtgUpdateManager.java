package com.offgridai.app;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * Process-wide singleton managing the shared MtgDatabase instance and background Scryfall updates.
 * Decouples online MTG updates from MainActivity's lifecycle so exiting or switching apps
 * mid-update NEVER throws an error or closes the database prematurely.
 */
public class MtgUpdateManager {

    public interface Listener {
        void onUpdateProgress(String status);
        void onUpdateFinished(boolean success, String finalStatus);
    }

    private static MtgUpdateManager instance;

    private final Context appContext;
    private final MtgDatabase mtgDb;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean updating = false;
    private volatile String lastStatus = "";
    private volatile boolean hasCompletedUnseen = false;
    private volatile boolean lastSuccess = false;
    private Listener listener;

    private MtgUpdateManager(Context ctx) {
        this.appContext = ctx.getApplicationContext();
        this.mtgDb = new MtgDatabase(this.appContext);
    }

    public static synchronized MtgUpdateManager getInstance(Context ctx) {
        if (instance == null) {
            instance = new MtgUpdateManager(ctx);
        }
        return instance;
    }

    public MtgDatabase getDatabase() {
        return mtgDb;
    }

    public boolean isUpdating() {
        return updating;
    }

    public String getLastStatus() {
        return lastStatus;
    }

    public synchronized void setListener(Listener l) {
        this.listener = l;
        if (l != null) {
            if (updating && lastStatus != null && lastStatus.length() > 0) {
                final String st = lastStatus;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Listener cur = getListenerSafe();
                        if (cur != null) cur.onUpdateProgress(st);
                    }
                });
            } else if (hasCompletedUnseen) {
                final boolean ok = lastSuccess;
                final String st = lastStatus;
                hasCompletedUnseen = false;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Listener cur = getListenerSafe();
                        if (cur != null) cur.onUpdateFinished(ok, st);
                    }
                });
            }
        }
    }

    private synchronized Listener getListenerSafe() {
        return listener;
    }

    public boolean startUpdate() {
        synchronized (this) {
            if (updating) return false;
            updating = true;
            hasCompletedUnseen = false;
            lastStatus = "Starting MTG update...";
        }
        try {
            Intent svc = new Intent(appContext, MtgUpdateService.class);
            appContext.startService(svc);
        } catch (Throwable t) {
            // Fallback directly to background thread if Android 8+ restricts background startService
            runUpdateWorker(null);
        }
        return true;
    }

    void runUpdateWorker(final Runnable onServiceDone) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    ok = mtgDb.updateFromScryfallOnline(new MtgDatabase.UpdateProgress() {
                        @Override
                        public void onProgress(final String status) {
                            lastStatus = status;
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    Listener cur = getListenerSafe();
                                    if (cur != null) cur.onUpdateProgress(status);
                                }
                            });
                        }
                    });
                } catch (Throwable t) {
                    ok = false;
                    lastStatus = "Update error: " + t.getMessage();
                }

                final boolean finalOk = ok;
                final String finalSt = lastStatus;
                synchronized (MtgUpdateManager.this) {
                    updating = false;
                    lastSuccess = finalOk;
                    if (listener == null) {
                        hasCompletedUnseen = true;
                    }
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Listener cur = getListenerSafe();
                        if (cur != null) cur.onUpdateFinished(finalOk, finalSt);
                    }
                });
                if (onServiceDone != null) {
                    try { onServiceDone.run(); } catch (Throwable ignored) { }
                }
            }
        }, "Tlamatini-MtgUpdater").start();
    }
}
