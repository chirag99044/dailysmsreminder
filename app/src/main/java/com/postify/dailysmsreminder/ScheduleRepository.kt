package com.postify.dailysmsreminder

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ScheduleMode {
    SAME_TIME,
    UNIQUE_TIME,
}

data class ContactSchedule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val phone: String = "",
    val customMessage: String = "",
    val hour: Int = 8,
    val minute: Int = 0,
    val enabled: Boolean = true,
    val alarmRequestCode: Int = 0,
)

data class ScheduleConfig(
    val isScheduleEnabled: Boolean = false,
    val scheduleMode: ScheduleMode = ScheduleMode.SAME_TIME,
    val sharedHour: Int = 8,
    val sharedMinute: Int = 0,
    val defaultMessage: String = "Good Morning!",
    val contacts: List<ContactSchedule> = emptyList(),
)

enum class SmsLogStatus {
    SENDING,
    SUCCESS,
    FAILED,
}

data class SmsLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val contactName: String = "",
    val phone: String = "",
    val messagePreview: String = "",
    val status: SmsLogStatus = SmsLogStatus.SENDING,
    val detail: String = "Sending...",
    val totalParts: Int = 1,
    val completedParts: Int = 0,
    val failedReason: String? = null,
)

object ScheduleRepository {

    private const val PREF_SCHEDULE = "schedule"
    private const val PREF_LOGS = "sms_logs"

    private const val KEY_CONFIG_JSON = "config_json"
    private const val KEY_NEXT_ALARM_CODE = "next_alarm_code"
    private const val KEY_LOGS_JSON = "logs_json"
    private const val MAX_LOG_ENTRIES = 200

    private val lock = Any()

    private val _configFlow = MutableStateFlow<ScheduleConfig?>(null)
    val configFlow: StateFlow<ScheduleConfig?> = _configFlow.asStateFlow()

    private val _logsFlow = MutableStateFlow<List<SmsLogEntry>>(emptyList())
    val logsFlow: StateFlow<List<SmsLogEntry>> = _logsFlow.asStateFlow()

    private fun schedulePrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_SCHEDULE, Context.MODE_PRIVATE)

    private fun logPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_LOGS, Context.MODE_PRIVATE)

    fun getConfig(context: Context): ScheduleConfig {
        synchronized(lock) {
            val prefs = schedulePrefs(context)
            val rawJson = prefs.getString(KEY_CONFIG_JSON, null)
            val config = if (rawJson != null) {
                parseConfig(rawJson)
            } else {
                migrateLegacyConfig(prefs)
            }
            _configFlow.value = config
            return config
        }
    }

    fun saveConfig(context: Context, config: ScheduleConfig): ScheduleConfig {
        synchronized(lock) {
            val prefs = schedulePrefs(context)
            var nextCode = prefs.getInt(KEY_NEXT_ALARM_CODE, 2000)
            val normalizedContacts = config.contacts.map { contact ->
                if (contact.alarmRequestCode >= 2000) {
                    contact
                } else {
                    val assigned = nextCode++
                    contact.copy(alarmRequestCode = assigned)
                }
            }
            val normalizedConfig = config.copy(contacts = normalizedContacts)
            prefs.edit {
                putInt(KEY_NEXT_ALARM_CODE, nextCode)
                putString(KEY_CONFIG_JSON, serializeConfig(normalizedConfig))
                putBoolean("enabled", normalizedConfig.isScheduleEnabled)
            }
            _configFlow.value = normalizedConfig
            return normalizedConfig
        }
    }

    fun getLogs(context: Context): List<SmsLogEntry> {
        synchronized(lock) {
            val rawJson = logPrefs(context).getString(KEY_LOGS_JSON, null)
            val logs = if (rawJson != null) parseLogs(rawJson) else emptyList()
            _logsFlow.value = logs
            return logs
        }
    }

    fun addLog(context: Context, entry: SmsLogEntry) {
        synchronized(lock) {
            val current = getLogsInternal(context).toMutableList()
            current.add(0, entry)
            val trimmed = if (current.size > MAX_LOG_ENTRIES) {
                current.subList(0, MAX_LOG_ENTRIES)
            } else {
                current
            }
            saveLogsInternal(context, trimmed)
        }
    }

    fun recordPartStatus(
        context: Context,
        logId: String,
        success: Boolean,
        detail: String,
    ) {
        synchronized(lock) {
            val current = getLogsInternal(context).toMutableList()
            val index = current.indexOfFirst { it.id == logId }
            if (index < 0) return

            val existing = current[index]
            val newCompleted = existing.completedParts + 1
            val failedReason = existing.failedReason ?: if (!success) detail else null

            val updatedStatus = when {
                failedReason != null -> SmsLogStatus.FAILED
                newCompleted >= existing.totalParts -> SmsLogStatus.SUCCESS
                else -> SmsLogStatus.SENDING
            }

            val updatedDetail = when (updatedStatus) {
                SmsLogStatus.SUCCESS -> if (existing.totalParts > 1) {
                    "Sent successfully (${existing.totalParts} parts)"
                } else {
                    "Sent successfully"
                }

                SmsLogStatus.FAILED -> failedReason ?: detail
                SmsLogStatus.SENDING -> "Sending part $newCompleted of ${existing.totalParts}..."
            }

            current[index] = existing.copy(
                status = updatedStatus,
                detail = updatedDetail,
                completedParts = newCompleted,
                failedReason = failedReason,
            )
            saveLogsInternal(context, current)
        }
    }

    fun clearLogs(context: Context) {
        synchronized(lock) {
            saveLogsInternal(context, emptyList())
        }
    }

    private fun getLogsInternal(context: Context): List<SmsLogEntry> {
        val rawJson = logPrefs(context).getString(KEY_LOGS_JSON, null)
        return if (rawJson != null) parseLogs(rawJson) else emptyList()
    }

    private fun saveLogsInternal(context: Context, logs: List<SmsLogEntry>) {
        logPrefs(context).edit {
            putString(KEY_LOGS_JSON, serializeLogs(logs))
        }
        _logsFlow.value = logs
    }

    private fun migrateLegacyConfig(prefs: SharedPreferences): ScheduleConfig {
        val legacyPhone = prefs.getString("phone", "")?.trim().orEmpty()
        val legacyMessage = prefs.getString("message", "Good Morning!") ?: "Good Morning!"
        val legacyHour = prefs.getInt("hour", 8)
        val legacyMinute = prefs.getInt("minute", 0)
        val legacyEnabled = prefs.getBoolean("enabled", false)

        val contacts = if (legacyPhone.isNotBlank()) {
            val code = prefs.getInt(KEY_NEXT_ALARM_CODE, 2000)
            prefs.edit { putInt(KEY_NEXT_ALARM_CODE, code + 1) }
            listOf(
                ContactSchedule(
                    name = "",
                    phone = legacyPhone,
                    customMessage = "",
                    hour = legacyHour,
                    minute = legacyMinute,
                    enabled = true,
                    alarmRequestCode = code,
                )
            )
        } else {
            emptyList()
        }

        val migrated = ScheduleConfig(
            isScheduleEnabled = legacyEnabled && contacts.isNotEmpty(),
            scheduleMode = ScheduleMode.SAME_TIME,
            sharedHour = legacyHour,
            sharedMinute = legacyMinute,
            defaultMessage = legacyMessage.ifBlank { "Good Morning!" },
            contacts = contacts,
        )
        prefs.edit {
            putString(KEY_CONFIG_JSON, serializeConfig(migrated))
        }
        return migrated
    }

    private fun serializeConfig(config: ScheduleConfig): String {
        val contactsArray = JSONArray()
        config.contacts.forEach { contact ->
            contactsArray.put(
                JSONObject().apply {
                    put("id", contact.id)
                    put("name", contact.name)
                    put("phone", contact.phone)
                    put("customMessage", contact.customMessage)
                    put("hour", contact.hour)
                    put("minute", contact.minute)
                    put("enabled", contact.enabled)
                    put("alarmRequestCode", contact.alarmRequestCode)
                }
            )
        }
        return JSONObject().apply {
            put("isScheduleEnabled", config.isScheduleEnabled)
            put("scheduleMode", config.scheduleMode.name)
            put("sharedHour", config.sharedHour)
            put("sharedMinute", config.sharedMinute)
            put("defaultMessage", config.defaultMessage)
            put("contacts", contactsArray)
        }.toString()
    }

    private fun parseConfig(rawJson: String): ScheduleConfig {
        return try {
            val obj = JSONObject(rawJson)
            val modeName = obj.optString("scheduleMode", ScheduleMode.SAME_TIME.name)
            val mode = ScheduleMode.entries.firstOrNull { it.name == modeName }
                ?: ScheduleMode.SAME_TIME
            val contactsJson = obj.optJSONArray("contacts") ?: JSONArray()
            val contacts = buildList {
                for (i in 0 until contactsJson.length()) {
                    val item = contactsJson.optJSONObject(i) ?: continue
                    add(
                        ContactSchedule(
                            id = item.optString("id", UUID.randomUUID().toString()),
                            name = item.optString("name", ""),
                            phone = item.optString("phone", ""),
                            customMessage = item.optString("customMessage", ""),
                            hour = item.optInt("hour", 8).coerceIn(0, 23),
                            minute = item.optInt("minute", 0).coerceIn(0, 59),
                            enabled = item.optBoolean("enabled", true),
                            alarmRequestCode = item.optInt("alarmRequestCode", 0),
                        )
                    )
                }
            }
            ScheduleConfig(
                isScheduleEnabled = obj.optBoolean("isScheduleEnabled", false),
                scheduleMode = mode,
                sharedHour = obj.optInt("sharedHour", 8).coerceIn(0, 23),
                sharedMinute = obj.optInt("sharedMinute", 0).coerceIn(0, 59),
                defaultMessage = obj.optString("defaultMessage", "Good Morning!"),
                contacts = contacts,
            )
        } catch (_: Exception) {
            ScheduleConfig()
        }
    }

    private fun serializeLogs(logs: List<SmsLogEntry>): String {
        val array = JSONArray()
        logs.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("timestamp", entry.timestamp)
                    put("contactName", entry.contactName)
                    put("phone", entry.phone)
                    put("messagePreview", entry.messagePreview)
                    put("status", entry.status.name)
                    put("detail", entry.detail)
                    put("totalParts", entry.totalParts)
                    put("completedParts", entry.completedParts)
                    if (entry.failedReason != null) {
                        put("failedReason", entry.failedReason)
                    }
                }
            )
        }
        return array.toString()
    }

    private fun parseLogs(rawJson: String): List<SmsLogEntry> {
        return try {
            val array = JSONArray(rawJson)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val statusName = item.optString("status", SmsLogStatus.FAILED.name)
                    val status = SmsLogStatus.entries.firstOrNull { it.name == statusName }
                        ?: SmsLogStatus.FAILED
                    add(
                        SmsLogEntry(
                            id = item.optString("id", UUID.randomUUID().toString()),
                            timestamp = item.optLong("timestamp", System.currentTimeMillis()),
                            contactName = item.optString("contactName", ""),
                            phone = item.optString("phone", ""),
                            messagePreview = item.optString("messagePreview", ""),
                            status = status,
                            detail = item.optString("detail", ""),
                            totalParts = item.optInt("totalParts", 1).coerceAtLeast(1),
                            completedParts = item.optInt("completedParts", 0).coerceAtLeast(0),
                            failedReason = if (item.has("failedReason")) {
                                item.optString("failedReason")
                            } else {
                                null
                            },
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
