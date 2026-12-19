package com.freeiptv.players.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.freeiptv.players.MainActivity
import com.freeiptv.players.data.ScheduledTaskEntity

class ScheduleReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DUR = "dur"
        const val EXTRA_IS_REC = "is_rec"
        private const val REMINDER_CHANNEL = "freeiptv_reminders"

        fun schedule(context: Context, task: ScheduledTaskEntity) {
            val am = context.getSystemService(AlarmManager::class.java)
            val intent = Intent(context, ScheduleReceiver::class.java).apply {
                putExtra(EXTRA_URL, task.streamUrl)
                putExtra(EXTRA_CHANNEL, task.channelName)
                putExtra(EXTRA_TITLE, task.programTitle)
                putExtra(EXTRA_DUR, task.durationMin)
                putExtra(EXTRA_IS_REC, task.isRecording)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                task.id.toInt(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.startAtMs, pi)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val channel = intent.getStringExtra(EXTRA_CHANNEL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val dur = intent.getIntExtra(EXTRA_DUR, 60)
        val isRec = intent.getBooleanExtra(EXTRA_IS_REC, false)

        if (isRec && url.isNotBlank()) {
            RecordingService.start(context, url, "$channel - $title", dur)
        } else {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(REMINDER_CHANNEL, "Program Hatırlatıcı", NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val openPi = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notif = NotificationCompat.Builder(context, REMINDER_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("FreeIPTV Players · Program Başlıyor")
                .setContentText("$channel: $title")
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build()
            nm.notify((System.currentTimeMillis() % 100000).toInt(), notif)
        }
    }
}
