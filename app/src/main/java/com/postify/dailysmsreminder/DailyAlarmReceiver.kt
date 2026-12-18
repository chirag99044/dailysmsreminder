package com.postify.dailysmsreminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.Calendar

class DailyAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val config = ScheduleRepository.getConfig(context)
        if (!config.isScheduleEnabled) {
            Log.d(TAG, "Alarm received while schedule is disabled; ignoring")
            return
        }

        val targetContactId = intent.getStringExtra(EXTRA_CONTACT_ID)

        if (targetContactId != null) {
            val contact = config.contacts.firstOrNull { it.id == targetContactId }
            if (contact == null || !contact.enabled) {
                Log.d(TAG, "Contact $targetContactId no longer active; skipping")
                return
            }

            if (config.scheduleMode == ScheduleMode.UNIQUE_TIME) {
                scheduleContactAlarm(context, contact)
            }

            val message = contact.customMessage.ifBlank { config.defaultMessage }.trim()
            SmsSender.sendToContact(context, contact, message)
        } else {
            // Batch alarm for SAME_TIME mode (or legacy requestCode 100)
            if (config.scheduleMode == ScheduleMode.SAME_TIME) {
                scheduleBatchAlarm(context, config.sharedHour, config.sharedMinute)
            }

            val activeContacts = config.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) {
                Log.d(TAG, "Batch alarm fired with no active contacts")
                return
            }

            SmsSender.sendToContacts(context, activeContacts, config.defaultMessage)
        }
    }

    companion object {
        private const val TAG = "DailySMS"
        private const val BATCH_REQUEST_CODE = 1000
        private const val LEGACY_REQUEST_CODE = 100
        private const val ACTION_BATCH_ALARM = "com.postify.dailysmsreminder.ACTION_BATCH_ALARM"
        private const val ACTION_CONTACT_ALARM = "com.postify.dailysmsreminder.ACTION_CONTACT_ALARM"
        private const val EXTRA_CONTACT_ID = "extra_contact_id"

        fun scheduleAll(context: Context) {
            val config = ScheduleRepository.getConfig(context)
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

            // Cancel legacy alarm if any
            alarmManager.cancel(getLegacyPendingIntent(context))

            // Cancel any previous alarms before re-registering current mode alarms
            alarmManager.cancel(getBatchPendingIntent(context))
            config.contacts.forEach { contact ->
                if (contact.alarmRequestCode >= 2000) {
                    alarmManager.cancel(getContactPendingIntent(context, contact))
                }
            }

            if (!config.isScheduleEnabled) return

            val activeContacts = config.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) return

            when (config.scheduleMode) {
                ScheduleMode.SAME_TIME -> {
                    scheduleBatchAlarm(context, config.sharedHour, config.sharedMinute)
                }

                ScheduleMode.UNIQUE_TIME -> {
                    activeContacts.forEach { contact ->
                        scheduleContactAlarm(context, contact)
                    }
                }
            }
        }

        fun cancelAll(context: Context) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.cancel(getLegacyPendingIntent(context))
            alarmManager.cancel(getBatchPendingIntent(context))

            val config = ScheduleRepository.getConfig(context)
            config.contacts.forEach { contact ->
                if (contact.alarmRequestCode >= 2000) {
                    alarmManager.cancel(getContactPendingIntent(context, contact))
                }
            }
        }

        fun cancelContact(context: Context, contact: ContactSchedule) {
            if (contact.alarmRequestCode < 2000) return
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.cancel(getContactPendingIntent(context, contact))
        }

        private fun scheduleBatchAlarm(
            context: Context,
            hour: Int,
            minute: Int,
        ) {
            val triggerAt = nextTriggerMillis(hour, minute)
            val pendingIntent = getBatchPendingIntent(context)
            setAlarm(context, triggerAt, pendingIntent)
            Log.d(TAG, "Scheduled batch alarm for $hour:$minute ($triggerAt)")
        }

        private fun scheduleContactAlarm(
            context: Context,
            contact: ContactSchedule,
        ) {
            val triggerAt = nextTriggerMillis(contact.hour, contact.minute)
            val pendingIntent = getContactPendingIntent(context, contact)
            setAlarm(context, triggerAt, pendingIntent)
            Log.d(
                TAG,
                "Scheduled contact alarm for ${contact.name.ifBlank { contact.phone }} at ${contact.hour}:${contact.minute}",
            )
        }

        private fun nextTriggerMillis(hour: Int, minute: Int): Long {
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)

                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            return calendar.timeInMillis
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

        private fun getBatchPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, DailyAlarmReceiver::class.java).apply {
                action = ACTION_BATCH_ALARM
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
        ): PendingIntent {
            val intent = Intent(context, DailyAlarmReceiver::class.java).apply {
                action = "$ACTION_CONTACT_ALARM.${contact.id}"
                putExtra(EXTRA_CONTACT_ID, contact.id)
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
