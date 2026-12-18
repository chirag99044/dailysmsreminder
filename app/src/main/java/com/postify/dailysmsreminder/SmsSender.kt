package com.postify.dailysmsreminder

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import java.util.UUID

object SmsSender {

    private const val TAG = "DailySMS"

    fun sendToContacts(
        context: Context,
        contacts: List<ContactSchedule>,
        defaultMessage: String,
    ): Int {
        var dispatched = 0
        contacts.forEach { contact ->
            val message = contact.customMessage.ifBlank { defaultMessage }.trim()
            if (sendToContact(context, contact, message)) {
                dispatched++
            }
        }
        return dispatched
    }

    fun sendToContact(
        context: Context,
        contact: ContactSchedule,
        message: String,
    ): Boolean {
        val phone = contact.phone.trim()
        val displayName = contact.name.ifBlank { phone }
        val logId = UUID.randomUUID().toString()

        if (phone.isBlank()) {
            Log.e(TAG, "Cannot send SMS: phone number is blank for $displayName")
            ScheduleRepository.addLog(
                context,
                SmsLogEntry(
                    id = logId,
                    contactName = contact.name,
                    phone = "(Empty)",
                    messagePreview = message,
                    status = SmsLogStatus.FAILED,
                    detail = "Phone number is empty",
                ),
            )
            return false
        }

        if (message.isBlank()) {
            Log.e(TAG, "Cannot send SMS to $phone: message is empty")
            ScheduleRepository.addLog(
                context,
                SmsLogEntry(
                    id = logId,
                    contactName = contact.name,
                    phone = phone,
                    messagePreview = "(Empty)",
                    status = SmsLogStatus.FAILED,
                    detail = "Message text is empty",
                ),
            )
            return false
        }

        if (context.checkSelfPermission(Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.e(TAG, "SMS permission is missing when sending to $phone")
            ScheduleRepository.addLog(
                context,
                SmsLogEntry(
                    id = logId,
                    contactName = contact.name,
                    phone = phone,
                    messagePreview = message,
                    status = SmsLogStatus.FAILED,
                    detail = "SEND_SMS permission not granted",
                ),
            )
            return false
        }

        return try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }

            if (smsManager == null) {
                Log.e(TAG, "SmsManager is unavailable on this device")
                ScheduleRepository.addLog(
                    context,
                    SmsLogEntry(
                        id = logId,
                        contactName = contact.name,
                        phone = phone,
                        messagePreview = message,
                        status = SmsLogStatus.FAILED,
                        detail = "SmsManager unavailable on this device",
                    ),
                )
                return false
            }

            val parts = smsManager.divideMessage(message)
            val totalParts = parts.size.coerceAtLeast(1)

            ScheduleRepository.addLog(
                context,
                SmsLogEntry(
                    id = logId,
                    contactName = contact.name,
                    phone = phone,
                    messagePreview = message,
                    status = SmsLogStatus.SENDING,
                    detail = if (totalParts > 1) {
                        "Sending $totalParts parts..."
                    } else {
                        "Sending..."
                    },
                    totalParts = totalParts,
                ),
            )

            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                for (index in parts.indices) {
                    sentIntents.add(createSentPendingIntent(context, logId, phone, index))
                }
                smsManager.sendMultipartTextMessage(
                    phone,
                    null,
                    parts,
                    sentIntents,
                    null,
                )
            } else {
                val sentIntent = createSentPendingIntent(context, logId, phone, 0)
                smsManager.sendTextMessage(
                    phone,
                    null,
                    message,
                    sentIntent,
                    null,
                )
            }

            Log.d(TAG, "SMS sending requested for $phone ($totalParts part(s), logId=$logId)")
            true
        } catch (e: Exception) {
            val errorMsg = e.localizedMessage ?: e.javaClass.simpleName
            Log.e(TAG, "Failed to send SMS to $phone: $errorMsg", e)
            ScheduleRepository.addLog(
                context,
                SmsLogEntry(
                    id = logId,
                    contactName = contact.name,
                    phone = phone,
                    messagePreview = message,
                    status = SmsLogStatus.FAILED,
                    detail = "Exception: $errorMsg",
                ),
            )
            false
        }
    }

    private fun createSentPendingIntent(
        context: Context,
        logId: String,
        phone: String,
        partIndex: Int,
    ): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).apply {
            action = "com.postify.dailysmsreminder.SMS_SENT.$logId.$partIndex"
            putExtra(SmsStatusReceiver.EXTRA_LOG_ID, logId)
            putExtra(SmsStatusReceiver.EXTRA_PHONE, phone)
        }
        val requestCode = (logId.hashCode() * 31) + partIndex
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
