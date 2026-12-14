package app.animo

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.animo.work.Work

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Registro en segundo plano", NotificationManager.IMPORTANCE_MIN)
        )
        nm.deleteNotificationChannel("reminders")
        nm.createNotificationChannel(
            NotificationChannel(CH_COUNTERS, "Contadores de medicación y sustancias", NotificationManager.IMPORTANCE_LOW)
        )
        Work.schedule(this)
    }

    companion object {
        const val CH_SERVICE = "service"
        const val CH_COUNTERS = "counters"
    }
}
