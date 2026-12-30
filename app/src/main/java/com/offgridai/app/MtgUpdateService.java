package com.offgridai.app;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * Lightweight background Android Service that keeps the process alive cleanly
 * while a user-initiated Scryfall MTG database update finishes, even if the user
 * exits or minimizes Tlamatini.
 */
public class MtgUpdateService extends Service {

    private boolean workerStarted = false;

    @Override
    public int onStartCommand(Intent intent, int flags, final int startId) {
        if (!workerStarted) {
            workerStarted = true;
            MtgUpdateManager.getInstance(this).runUpdateWorker(new Runnable() {
                @Override
                public void run() {
                    workerStarted = false;
                    stopSelf(startId);
                }
            });
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
