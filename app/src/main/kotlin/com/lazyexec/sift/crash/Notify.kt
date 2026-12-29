package com.lazyexec.sift.crash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.lazyexec.sift.MainActivity
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.str

object Notify {
    const val WATCH = "watch"
    const val CRASH = "crash"
    private val nm
        get() = app.getSystemService(NotificationManager::class.java)

    fun channels(c: Context) {
        val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(
            NotificationChannel(WATCH, str(R.string.notify_watch), NotificationManager.IMPORTANCE_MIN)
        )
        m.createNotificationChannel(
            NotificationChannel(CRASH, str(R.string.tab_crashes), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun recorded(f: java.io.File, why: String) {
        val open =
            Intent(app, MainActivity::class.java)
                .putExtra("recording", f.name)
                .setData(android.net.Uri.parse("sift:recording/${f.lastModified()}"))
        nm.notify(
            "recording",
            3,
            Notification.Builder(app, CRASH)
                .setSmallIcon(R.drawable.ic_record)
                .setContentTitle(str(R.string.notify_recorded))
                .setContentText(why)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        0,
                        open,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
                .build(),
        )
    }

    val allowed
        get() = nm.areNotificationsEnabled()

    fun crash(c: Crash) {
        val open =
            Intent(app, MainActivity::class.java)
                .putExtra("crash", c.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setData(android.net.Uri.parse("sift:crash/${c.id}"))
        nm.notify(
            c.pkg,
            2,
            Notification.Builder(app, CRASH)
                .setSmallIcon(R.drawable.ic_crash)
                .setContentTitle(str(R.string.notify_crash, Names.label(c.pkg), c.type.label))
                .setContentText(c.title.ifEmpty { c.problem.why })
                .setStyle(Notification.BigTextStyle().bigText(c.title.ifEmpty { c.problem.why }))
                .setWhen(c.time)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        0,
                        open,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
                .build(),
        )
    }
}
