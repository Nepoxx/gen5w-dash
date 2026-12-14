package cherrise.quietstart;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After the head unit starts: if the owner turned automatic mode on, run the watcher once. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Store.auto(context)) return;
        context.startService(new Intent(context, NoticeService.class));
    }
}
