package app.animo.collect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.animo.work.Work

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        TrackerService.start(ctx)
        LocationTracking.start(ctx)
        Work.schedule(ctx)
    }
}
