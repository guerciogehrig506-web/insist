package com.example.persistence

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

object ReminderScheduler {
    private const val CHANNEL_ID = "task_reminders"
    private const val EXTRA_TASK_ID = "task_id"

    fun ensureNotificationChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.reminder_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.reminder_channel_description)
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    fun schedule(context: Context, task: TaskItem) {
        val triggerAt = task.reminderAt ?: return
        if (triggerAt <= System.currentTimeMillis()) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = reminderPendingIntent(context, task)

        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (canExact) {
            // 精确定时并允许在 Doze 下唤醒，保证后台准时提醒
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent,
            )
        } else {
            // 无精确闹钟权限时退化为闹钟型定时，系统同样保证准时唤醒
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerAt, contentPendingIntent(context, task)),
                pendingIntent,
            )
        }
    }

    private fun contentPendingIntent(context: Context, task: TaskItem): PendingIntent =
        PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun cancel(context: Context, taskId: String) {
        val pendingIntent = reminderPendingIntent(context, taskId, null)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    fun rescheduleAll(context: Context) {
        ensureNotificationChannel(context)
        val store = TaskStore(context)
        val tasks = store.load()
        val now = System.currentTimeMillis()
        var changed = false

        tasks.forEach { task ->
            val reminderAt = task.reminderAt ?: return@forEach
            if (reminderAt <= now) {
                when {
                    task.isHabit && task.repeatMode != RepeatMode.NONE -> {
                        task.reminderAt = nextOccurrence(task.reminderAt!!, task.repeatMode, now)
                        changed = true
                    }
                    task.repeatMode == RepeatMode.NONE -> {
                        task.reminderAt = null
                        changed = true
                    }
                }
            }
            if (!task.isCompleted && task.reminderAt != null) {
                schedule(context, task)
            }
        }

        if (changed) store.save(tasks)
    }

    fun nextOccurrence(
        timestamp: Long,
        repeatMode: RepeatMode,
        after: Long = System.currentTimeMillis(),
    ): Long {
        if (repeatMode == RepeatMode.NONE) return timestamp
        val calendar = Calendar.getInstance().apply { timeInMillis = timestamp }
        do {
            calendar.add(
                Calendar.DAY_OF_YEAR,
                if (repeatMode == RepeatMode.DAILY) 1 else 7,
            )
        } while (calendar.timeInMillis <= after)
        return calendar.timeInMillis
    }

    private fun reminderPendingIntent(context: Context, task: TaskItem): PendingIntent =
        reminderPendingIntent(context, task.id, task.title)

    private fun reminderPendingIntent(
        context: Context,
        taskId: String,
        title: String?,
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(Intent.EXTRA_TITLE, title)
        }
        return PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun showReminder(context: Context, task: TaskItem) {
        ensureNotificationChannel(context)
        // 通知分开关：习惯走「习惯打卡提醒」，普通待办走「待办提醒」
        val allowed = if (task.isHabit) {
            AppSettings.notifyHabits(context)
        } else {
            AppSettings.notifyTasks(context)
        }
        if (!allowed) return
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED ||
            !NotificationManagerCompat.from(context).areNotificationsEnabled()
        ) {
            return
        }
        postNotification(context, task)
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(context: Context, task: TaskItem) {
        val openApp = PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(
            if (task.isHabit) R.string.habit_reminder_text else R.string.task_reminder_text,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_today)
            .setContentTitle(task.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        NotificationManagerCompat.from(context).notify(task.id.hashCode(), notification)
    }

    internal fun isSameDay(first: Long, second: Long): Boolean {
        val firstCalendar = Calendar.getInstance().apply { timeInMillis = first }
        val secondCalendar = Calendar.getInstance().apply { timeInMillis = second }
        return firstCalendar.get(Calendar.YEAR) == secondCalendar.get(Calendar.YEAR) &&
            firstCalendar.get(Calendar.DAY_OF_YEAR) == secondCalendar.get(Calendar.DAY_OF_YEAR)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val store = TaskStore(context)
        val tasks = store.load()
        val task = tasks.find { it.id == taskId } ?: return
        val now = System.currentTimeMillis()

        val habitAlreadyChecked = task.isHabit && task.lastCheckIn?.let {
            ReminderScheduler.isSameDay(it, now)
        } == true
        if (!task.isCompleted && !habitAlreadyChecked) {
            ReminderScheduler.showReminder(context, task)
        }

        when {
            task.isHabit && task.repeatMode != RepeatMode.NONE -> {
                task.reminderAt = ReminderScheduler.nextOccurrence(
                    task.reminderAt ?: now,
                    task.repeatMode,
                    now,
                )
                store.save(tasks)
                ReminderScheduler.schedule(context, task)
            }
            task.repeatMode == RepeatMode.NONE -> {
                task.reminderAt = null
                store.save(tasks)
            }
        }
    }

    private companion object {
        const val EXTRA_TASK_ID = "task_id"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ReminderScheduler.rescheduleAll(context)
        }
    }
}
