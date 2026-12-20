package com.postify.dailysmsreminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import java.util.Calendar

class DailyAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val config = ScheduleRepository.getConfig(context)
        if (!config.isScheduleEnabled) {
            Log.d(TAG, "Alarm received while schedule is disabled; ignoring")
            return
        }

        val targetContactId = intent.getStringExtra(EXTRA_CONTACT_ID)
        val scheduledAtMillis = intent.getLongExtra(EXTRA_TRIGGER_AT_MILLIS, -1L)
        val now = System.currentTimeMillis()

        if (targetContactId != null) {
            if (config.scheduleMode != ScheduleMode.UNIQUE_TIME) {
                Log.d(TAG, "Ignoring contact alarm because current mode is ${config.scheduleMode}")
                return
            }

            val contact = config.contacts.firstOrNull { it.id == targetContactId }
            if (contact == null || !contact.enabled || contact.phone.isBlank()) {
                Log.d(TAG, "Contact $targetContactId no longer active; skipping")
                return
            }

            if (scheduledAtMillis > 0L && !matchesScheduledClock(scheduledAtMillis, contact.hour, contact.minute)) {
                Log.d(TAG, "Ignoring stale contact alarm for ${contact.id}; rescheduling")
                scheduleContactAlarm(context, contact, forceNextDayIfDispatchedToday = true)
                return
            }

            if (scheduledAtMillis > 0L && now < scheduledAtMillis - EARLY_TOLERANCE_MILLIS) {
                Log.d(
                    TAG,
                    "Contact alarm fired early (now=$now, scheduled=$scheduledAtMillis); re-arming for exact time",
                )
                setAlarm(
                    context = context,
                    triggerAtMillis = scheduledAtMillis,
                    pendingIntent = getContactPendingIntent(context, contact, scheduledAtMillis),
                )
                return
            }

            val guardKey = contactGuardKey(contact.id)
            val alreadySentToday = hasDispatchedToday(context, guardKey, contact.hour, contact.minute, now)
            if (alreadySentToday) {
                Log.d(TAG, "Duplicate alarm ignored for contact ${contact.id} at ${contact.hour}:${contact.minute}")
                scheduleContactAlarm(context, contact, forceNextDay = true)
                return
            }

            markDispatchedToday(context, guardKey, contact.hour, contact.minute, now)
            scheduleContactAlarm(context, contact, forceNextDay = true)

            val message = contact.customMessage.ifBlank { config.defaultMessage }.trim()
            SmsSender.sendToContact(context, contact, message)
        } else {
            if (config.scheduleMode != ScheduleMode.SAME_TIME) {
                Log.d(TAG, "Ignoring batch alarm because current mode is ${config.scheduleMode}")
                return
            }

            if (scheduledAtMillis > 0L && !matchesScheduledClock(scheduledAtMillis, config.sharedHour, config.sharedMinute)) {
                Log.d(TAG, "Ignoring stale batch alarm; rescheduling")
                scheduleBatchAlarm(context, config.sharedHour, config.sharedMinute, forceNextDayIfDispatchedToday = true)
                return
            }

            if (scheduledAtMillis > 0L && now < scheduledAtMillis - EARLY_TOLERANCE_MILLIS) {
                Log.d(
                    TAG,
                    "Batch alarm fired early (now=$now, scheduled=$scheduledAtMillis); re-arming for exact time",
                )
                setAlarm(
                    context = context,
                    triggerAtMillis = scheduledAtMillis,
                    pendingIntent = getBatchPendingIntent(context, scheduledAtMillis),
                )
                return
            }

            val activeContacts = config.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) {
                Log.d(TAG, "Batch alarm fired with no active contacts")
                return
            }

            val alreadySentToday = hasDispatchedToday(
                context = context,
                key = BATCH_GUARD_KEY,
                hour = config.sharedHour,
                minute = config.sharedMinute,
                nowMillis = now,
            )
            if (alreadySentToday) {
                Log.d(TAG, "Duplicate batch alarm ignored at ${config.sharedHour}:${config.sharedMinute}")
                scheduleBatchAlarm(context, config.sharedHour, config.sharedMinute, forceNextDay = true)
                return
            }

            markDispatchedToday(context, BATCH_GUARD_KEY, config.sharedHour, config.sharedMinute, now)
            scheduleBatchAlarm(context, config.sharedHour, config.sharedMinute, forceNextDay = true)

            SmsSender.sendToContacts(context, activeContacts, config.defaultMessage)
        }
    }

    companion object {
        private const val TAG = "DailySMS"
        private const val PREF_DISPATCH_GUARD = "alarm_dispatch_guard"
        private const val BATCH_GUARD_KEY = "batch"
        private const val BATCH_REQUEST_CODE = 1000
        private const val LEGACY_REQUEST_CODE = 100
        private const val EARLY_TOLERANCE_MILLIS = 30_000L
        private const val ACTION_BATCH_ALARM = "com.postify.dailysmsreminder.ACTION_BATCH_ALARM"
        private const val ACTION_CONTACT_ALARM = "com.postify.dailysmsreminder.ACTION_CONTACT_ALARM"
        private const val EXTRA_CONTACT_ID = "extra_contact_id"
        private const val EXTRA_TRIGGER_AT_MILLIS = "extra_trigger_at_millis"

        private val guardLock = Any()

        fun scheduleAll(context: Context) {
            val config = ScheduleRepository.getConfig(context)
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

            // Cancel legacy alarm if any
            alarmManager.cancel(getLegacyPendingIntent(context))

            // Cancel any previous alarms before re-registering current mode alarms
            alarmManager.cancel(getBatchPendingIntent(context, 0L))
            config.contacts.forEach { contact ->
                if (contact.alarmRequestCode >= 2000) {
                    alarmManager.cancel(getContactPendingIntent(context, contact, 0L))
                }
            }

            if (!config.isScheduleEnabled) return

            val activeContacts = config.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) return

            when (config.scheduleMode) {
                ScheduleMode.SAME_TIME -> {
                    scheduleBatchAlarm(
                        context = context,
                        hour = config.sharedHour,
                        minute = config.sharedMinute,
                        forceNextDayIfDispatchedToday = true,
                    )
                }

                ScheduleMode.UNIQUE_TIME -> {
                    activeContacts.forEach { contact ->
                        scheduleContactAlarm(
                            context = context,
                            contact = contact,
                            forceNextDayIfDispatchedToday = true,
                        )
                    }
                }
            }
        }

        fun cancelAll(context: Context) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.cancel(getLegacyPendingIntent(context))
            alarmManager.cancel(getBatchPendingIntent(context, 0L))

            val config = ScheduleRepository.getConfig(context)
            config.contacts.forEach { contact ->
                if (contact.alarmRequestCode >= 2000) {
                    alarmManager.cancel(getContactPendingIntent(context, contact, 0L))
                }
            }
            clearAllDispatchGuards(context)
        }

        fun cancelContact(context: Context, contact: ContactSchedule) {
            if (contact.alarmRequestCode >= 2000) {
                val alarmManager = context.getSystemService(AlarmManager::class.java)
                alarmManager?.cancel(getContactPendingIntent(context, contact, 0L))
            }
            clearDispatchGuard(context, contactGuardKey(contact.id))
        }

        private fun scheduleBatchAlarm(
            context: Context,
            hour: Int,
            minute: Int,
            forceNextDay: Boolean = false,
            forceNextDayIfDispatchedToday: Boolean = false,
        ) {
            val now = System.currentTimeMillis()
            val shouldForceNextDay = forceNextDay || (
                forceNextDayIfDispatchedToday &&
                    hasDispatchedToday(context, BATCH_GUARD_KEY, hour, minute, now)
                )
            val triggerAt = nextTriggerMillis(hour, minute, now, shouldForceNextDay)
            val pendingIntent = getBatchPendingIntent(context, triggerAt)
            setAlarm(context, triggerAt, pendingIntent)
            Log.d(TAG, "Scheduled batch alarm for $hour:$minute ($triggerAt, nextDay=$shouldForceNextDay)")
        }

        private fun scheduleContactAlarm(
            context: Context,
            contact: ContactSchedule,
            forceNextDay: Boolean = false,
            forceNextDayIfDispatchedToday: Boolean = false,
        ) {
            val now = System.currentTimeMillis()
            val shouldForceNextDay = forceNextDay || (
                forceNextDayIfDispatchedToday &&
                    hasDispatchedToday(context, contactGuardKey(contact.id), contact.hour, contact.minute, now)
                )
            val triggerAt = nextTriggerMillis(contact.hour, contact.minute, now, shouldForceNextDay)
            val pendingIntent = getContactPendingIntent(context, contact, triggerAt)
            setAlarm(context, triggerAt, pendingIntent)
            Log.d(
                TAG,
                "Scheduled contact alarm for ${contact.name.ifBlank { contact.phone }} at ${contact.hour}:${contact.minute} ($triggerAt, nextDay=$shouldForceNextDay)",
            )
        }

        private fun nextTriggerMillis(
            hour: Int,
            minute: Int,
            nowMillis: Long = System.currentTimeMillis(),
            forceNextDay: Boolean = false,
        ): Long {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)

                if (forceNextDay) {
                    if (timeInMillis <= nowMillis + EARLY_TOLERANCE_MILLIS) {
                        add(Calendar.DAY_OF_YEAR, 1)
                    } else {
                        // Even if fired early (within tolerance or slightly before), push to tomorrow
                        val tomorrow = Calendar.getInstance().apply {
                            timeInMillis = nowMillis
                            add(Calendar.DAY_OF_YEAR, 1)
                            set(Calendar.HOUR_OF_DAY, hour)
                            set(Calendar.MINUTE, minute)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        timeInMillis = tomorrow.timeInMillis
                    }
                } else if (timeInMillis <= nowMillis) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            return calendar.timeInMillis
        }

        private fun matchesScheduledClock(
            scheduledAtMillis: Long,
            expectedHour: Int,
            expectedMinute: Int,
        ): Boolean {
            val cal = Calendar.getInstance().apply { timeInMillis = scheduledAtMillis }
            return cal.get(Calendar.HOUR_OF_DAY) == expectedHour &&
                cal.get(Calendar.MINUTE) == expectedMinute
        }

        private fun contactGuardKey(contactId: String): String = "contact_$contactId"

        private fun slotToken(hour: Int, minute: Int, nowMillis: Long): String {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val year = cal.get(Calendar.YEAR)
            val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
            return "$year-$dayOfYear:$hour:$minute"
        }

        private fun hasDispatchedToday(
            context: Context,
            key: String,
            hour: Int,
            minute: Int,
            nowMillis: Long,
        ): Boolean {
            synchronized(guardLock) {
                val prefs = context.applicationContext.getSharedPreferences(PREF_DISPATCH_GUARD, Context.MODE_PRIVATE)
                return prefs.getString(key, null) == slotToken(hour, minute, nowMillis)
            }
        }

        private fun markDispatchedToday(
            context: Context,
            key: String,
            hour: Int,
            minute: Int,
            nowMillis: Long,
        ) {
            synchronized(guardLock) {
                val prefs = context.applicationContext.getSharedPreferences(PREF_DISPATCH_GUARD, Context.MODE_PRIVATE)
                prefs.edit { putString(key, slotToken(hour, minute, nowMillis)) }
            }
        }

        private fun clearDispatchGuard(context: Context, key: String) {
            synchronized(guardLock) {
                val prefs = context.applicationContext.getSharedPreferences(PREF_DISPATCH_GUARD, Context.MODE_PRIVATE)
                prefs.edit { remove(key) }
            }
        }

        private fun clearAllDispatchGuards(context: Context) {
            synchronized(guardLock) {
                val prefs = context.applicationContext.getSharedPreferences(PREF_DISPATCH_GUARD, Context.MODE_PRIVATE)
                prefs.edit { clear() }
            }
        }

        private fun setAlarm(
            context: Context,
            triggerAtMillis: Long,
            pendingIntent: PendingIntent,
        ) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) &&
                !alarmManager.canScheduleExactAlarms()
            ) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            }
        }

        private fun getBatchPendingIntent(
            context: Context,
            triggerAtMillis: Long,
        ): PendingIntent {
            val intent = Intent(context, DailyAlarmReceiver::class.java).apply {
                action = ACTION_BATCH_ALARM
                if (triggerAtMillis > 0L) {
                    putExtra(EXTRA_TRIGGER_AT_MILLIS, triggerAtMillis)
                }
            }
            return PendingIntent.getBroadcast(
                context,
                BATCH_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun getContactPendingIntent(
            context: Context,
            contact: ContactSchedule,
            triggerAtMillis: Long,
        ): PendingIntent {
            val intent = Intent(context, DailyAlarmReceiver::class.java).apply {
                action = "$ACTION_CONTACT_ALARM.${contact.id}"
                putExtra(EXTRA_CONTACT_ID, contact.id)
                if (triggerAtMillis > 0L) {
                    putExtra(EXTRA_TRIGGER_AT_MILLIS, triggerAtMillis)
                }
            }
            return PendingIntent.getBroadcast(
                context,
                contact.alarmRequestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun getLegacyPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, DailyAlarmReceiver::class.java)
            return PendingIntent.getBroadcast(
                context,
                LEGACY_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
