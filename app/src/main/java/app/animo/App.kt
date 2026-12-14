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
        nm.createNotificationChannel(
            NotificationChannel(CH_REMINDERS, "Medicación y sustancias", NotificationManager.IMPORTANCE_DEFAULT)
        )
        Work.schedule(this)
    }

    companion object {
        const val CH_SERVICE = "service"
        const val CH_REMINDERS = "reminders"
    }
}
