package com.postify.dailysmsreminder

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val logId = intent.getStringExtra(EXTRA_LOG_ID) ?: return
        val phone = intent.getStringExtra(EXTRA_PHONE).orEmpty()

        val success = resultCode == Activity.RESULT_OK
        val detail = if (success) {
            "Sent successfully"
        } else {
            val errorCode = intent.getIntExtra("errorCode", -1)
            val reason = when (resultCode) {
                SmsManager.RESULT_ERROR_GENERIC_FAILURE ->
                    if (errorCode >= 0) "Generic failure (error code $errorCode)" else "Generic failure"
                SmsManager.RESULT_ERROR_RADIO_OFF ->
                    "Radio off (Airplane mode or cellular disabled)"
                SmsManager.RESULT_ERROR_NULL_PDU ->
                    "Null PDU provided"
                SmsManager.RESULT_ERROR_NO_SERVICE ->
                    "No cellular service available"
                SmsManager.RESULT_ERROR_LIMIT_EXCEEDED ->
                    "SMS sending limit exceeded"
                SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED ->
                    "Short code SMS not allowed"
                SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED ->
                    "Short code SMS permanently denied"
                else ->
                    "SMS failed (result code $resultCode)"
            }
            Log.e(TAG, "SMS failed for $phone: $reason")
            reason
        }

        if (success) {
            Log.d(TAG, "SMS sent successfully to $phone (logId=$logId)")
        }

        ScheduleRepository.recordPartStatus(
            context = context,
            logId = logId,
            success = success,
            detail = detail,
        )
    }

    companion object {
        private const val TAG = "DailySMS"
        const val EXTRA_LOG_ID = "extra_log_id"
        const val EXTRA_PHONE = "extra_phone"
    }
}
