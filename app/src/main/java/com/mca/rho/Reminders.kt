package com.mca.rho

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

internal object ReminderScheduler {
    private const val CHANNEL = "card_reminders"

    private fun pending(context: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, ReminderReceiver::class.java).setAction("com.mca.rho.REMIND")
            .setData(Uri.parse("rho://reminders/$id")).putExtra("reminder_id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun exact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun schedule(context: Context, reminder: CardReminder) {
        if (reminder.reached || reminder.time <= System.currentTimeMillis()) return
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = pending(context, reminder.id)
        try {
            if (exact(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.time, intent)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.time, intent)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.time, intent)
        }
    }

    fun cancel(context: Context, id: Long) {
        val intent = pending(context, id)
        context.getSystemService(AlarmManager::class.java).cancel(intent)
        intent.cancel()
        context.getSystemService(NotificationManager::class.java).cancel("reminder:$id", 0)
    }

    fun reschedule(context: Context) {
        MasterDb(context).use { db ->
            db.reminders().filterNot { it.reached }.forEach {
                if (it.time > System.currentTimeMillis()) schedule(context, it) else db.markReached(it.id)
            }
        }
    }

    fun notificationsEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun notify(context: Context, reminder: CardReminder) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Card reminders", NotificationManager.IMPORTANCE_HIGH))
        if (!notificationsEnabled(context)) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, InitActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val public = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Rho reminder").setContentText("Open Rho to see your reminder.").build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Rho reminder")
            .setContentText(reminder.name).setContentIntent(open).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setPriority(NotificationCompat.PRIORITY_HIGH).build()
        try { manager.notify("reminder:${reminder.id}", 0, notification) } catch (_: SecurityException) { /* Permission revoked since check. */ }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.mca.rho.REMIND") return
        val pending = goAsync()
        Thread {
            try {
                MasterDb(context).use { db ->
                    val id = intent.getLongExtra("reminder_id", -1)
                    val reminder = db.reminders().firstOrNull { it.id == id && !it.reached } ?: return@use
                    if (reminder.time > System.currentTimeMillis() + 1000) return@use
                    db.markReached(id)
                    ReminderScheduler.notify(context, reminder)
                }
            } catch (_: Exception) { Log.w("RhoReminders", "Could not deliver reminder") }
            finally { pending.finish() }
        }.start()
    }
}

class ReminderRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) return
        val pending = goAsync()
        Thread {
            try { ReminderScheduler.reschedule(context) }
            catch (_: Exception) { Log.w("RhoReminders", "Could not restore reminders") }
            finally { pending.finish() }
        }.start()
    }
}
