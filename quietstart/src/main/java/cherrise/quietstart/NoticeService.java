package cherrise.quietstart;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;

/**
 * Tries to hide the startup notice a few times as the head unit comes up (the notice may not exist yet at
 * the first try), only in Park, then stops itself. It never stays running.
 */
public final class NoticeService extends Service {
    /** seconds after start; every attempt is skipped unless the car reports Park */
    private static final int[] AT = {1, 2, 4, 8, 15, 30, 60, 120};
    private Handler handler;
    private boolean running;
    private int next;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        running = true;
        next = 0;
        handler = new Handler();
        Store.log(this, "auto: started");
        schedule();
        return START_NOT_STICKY;
    }

    private void schedule() {
        if (next >= AT.length) { Store.log(this, "auto: finished"); stopSelf(); return; }
        final int index = next;
        long delay = (AT[index] - (index == 0 ? 0 : AT[index - 1])) * 1000L;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                Notice.Result r = Notice.dismiss(NoticeService.this);
                Store.log(NoticeService.this, "auto @" + AT[index] + "s: " + r.text);
                next = index + 1;
                schedule();
            }
        }, delay);
    }

    @Override public void onDestroy() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
