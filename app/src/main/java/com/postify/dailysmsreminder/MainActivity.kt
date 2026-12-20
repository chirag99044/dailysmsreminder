package com.postify.dailysmsreminder

import android.Manifest
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsMessage
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.postify.dailysmsreminder.ui.theme.DailySmsReminderTheme
import com.postify.dailysmsreminder.ui.theme.ErrorContainerDark
import com.postify.dailysmsreminder.ui.theme.ErrorContainerLight
import com.postify.dailysmsreminder.ui.theme.ErrorRed
import com.postify.dailysmsreminder.ui.theme.ErrorRedDark
import com.postify.dailysmsreminder.ui.theme.PendingAmber
import com.postify.dailysmsreminder.ui.theme.PendingAmberDark
import com.postify.dailysmsreminder.ui.theme.PendingContainerDark
import com.postify.dailysmsreminder.ui.theme.PendingContainerLight
import com.postify.dailysmsreminder.ui.theme.SuccessContainerDark
import com.postify.dailysmsreminder.ui.theme.SuccessContainerLight
import com.postify.dailysmsreminder.ui.theme.SuccessGreen
import com.postify.dailysmsreminder.ui.theme.SuccessGreenDark
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AppTab {
    SCHEDULE,
    LOGS,
}

private enum class LogFilter {
    ALL,
    SUCCESS,
    FAILED,
}

private enum class PendingSmsAction {
    START_SCHEDULE,
    SEND_NOW,
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        ScheduleRepository.getConfig(this)
        ScheduleRepository.getLogs(this)

        setContent {
            DailySmsReminderTheme {
                DailySmsApp()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ScheduleRepository.getLogs(this)
        val config = ScheduleRepository.getConfig(this)
        if (config.isScheduleEnabled && hasSmsPermission()) {
            DailyAlarmReceiver.scheduleAll(this)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun DailySmsApp() {
        val configState by ScheduleRepository.configFlow.collectAsState()
        val config = configState ?: remember { ScheduleRepository.getConfig(this@MainActivity) }
        val logs by ScheduleRepository.logsFlow.collectAsState()

        var selectedTab by remember { mutableStateOf(AppTab.SCHEDULE) }
        var logFilter by remember { mutableStateOf(LogFilter.ALL) }
        var pendingAction by remember { mutableStateOf<PendingSmsAction?>(null) }
        var editingContact by remember { mutableStateOf<ContactSchedule?>(null) }
        var showContactDialog by remember { mutableStateOf(false) }

        val snackbarHostState = remember { SnackbarHostState() }
        val coroutineScope = rememberCoroutineScope()

        fun showMessage(text: String) {
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(text)
            }
        }

        fun updateConfig(newConfig: ScheduleConfig, rescheduleIfActive: Boolean = true) {
            val saved = ScheduleRepository.saveConfig(this@MainActivity, newConfig)
            if (rescheduleIfActive && saved.isScheduleEnabled && hasSmsPermission()) {
                DailyAlarmReceiver.scheduleAll(this@MainActivity)
            }
        }

        fun performStartSchedule(currentConfig: ScheduleConfig) {
            val activeContacts = currentConfig.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) {
                showMessage("Add and enable at least one contact first.")
                return
            }

            val missingMessage = activeContacts.any {
                it.customMessage.isBlank() && currentConfig.defaultMessage.isBlank()
            }
            if (missingMessage) {
                showMessage("Enter a default message or a custom message for every contact.")
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val alarmManager = getSystemService(AlarmManager::class.java)
                if (alarmManager != null && !alarmManager.canScheduleExactAlarms()) {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.fromParts("package", packageName, null),
                        )
                    )
                    showMessage("Allow exact alarms in Settings, then return to the app.")
                    return
                }
            }

            val enabledConfig = ScheduleRepository.saveConfig(
                this@MainActivity,
                currentConfig.copy(isScheduleEnabled = true),
            )
            DailyAlarmReceiver.scheduleAll(this@MainActivity)
            val modeText = if (enabledConfig.scheduleMode == ScheduleMode.SAME_TIME) {
                "at ${formatTime(enabledConfig.sharedHour, enabledConfig.sharedMinute)}"
            } else {
                "with unique times"
            }
            showMessage("Scheduled daily SMS for ${activeContacts.size} contact(s) $modeText.")
        }

        fun performSendNow(currentConfig: ScheduleConfig) {
            val activeContacts = currentConfig.contacts.filter { it.enabled && it.phone.isNotBlank() }
            if (activeContacts.isEmpty()) {
                showMessage("Add and enable at least one contact first.")
                return
            }
            val missingMessage = activeContacts.any {
                it.customMessage.isBlank() && currentConfig.defaultMessage.isBlank()
            }
            if (missingMessage) {
                showMessage("Enter a default message or a custom message for every contact.")
                return
            }

            val dispatched = SmsSender.sendToContacts(
                context = this@MainActivity,
                contacts = activeContacts,
                defaultMessage = currentConfig.defaultMessage,
            )
            showMessage("Sending $dispatched message(s). Check Logs tab for status.")
            selectedTab = AppTab.LOGS
        }

        val contactPickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                val uri = result.data?.data ?: return@rememberLauncherForActivityResult
                val (pickedName, pickedPhone) = extractContactDetails(uri)
                if (pickedPhone.isBlank()) {
                    showMessage("Could not read phone number from selected contact.")
                    return@rememberLauncherForActivityResult
                }
                val alreadyExists = config.contacts.any {
                    normalizePhone(it.phone) == normalizePhone(pickedPhone)
                }
                if (alreadyExists) {
                    showMessage("$pickedPhone is already in your recipient list.")
                    return@rememberLauncherForActivityResult
                }
                val newContact = ContactSchedule(
                    name = pickedName,
                    phone = pickedPhone,
                    hour = config.sharedHour,
                    minute = config.sharedMinute,
                    enabled = true,
                )
                updateConfig(config.copy(contacts = config.contacts + newContact))
                val label = pickedName.ifBlank { pickedPhone }
                showMessage("Added $label.")
            }
        }

        val smsPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            val action = pendingAction
            pendingAction = null
            if (granted) {
                when (action) {
                    PendingSmsAction.START_SCHEDULE -> performStartSchedule(config)
                    PendingSmsAction.SEND_NOW -> performSendNow(config)
                    null -> Unit
                }
            } else {
                showMessage("SMS permission is required to send messages.")
            }
        }

        LaunchedEffect(Unit) {
            ScheduleRepository.getLogs(this@MainActivity)
        }

        val failedCount = logs.count { it.status == SmsLogStatus.FAILED }
        val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppLogoBadge(modifier = Modifier.size(38.dp))
                            Column {
                                Text(
                                    text = "Daily SMS Reminder",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (config.isScheduleEnabled) {
                                        val count = config.contacts.count { it.enabled && it.phone.isNotBlank() }
                                        "Active • $count recipient(s)"
                                    } else {
                                        "Schedule paused"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (config.isScheduleEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    },
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == AppTab.SCHEDULE,
                        onClick = { selectedTab = AppTab.SCHEDULE },
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_schedule),
                                contentDescription = "Schedule",
                            )
                        },
                        label = { Text("Schedule") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == AppTab.LOGS,
                        onClick = { selectedTab = AppTab.LOGS },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (failedCount > 0) {
                                        Badge(
                                            containerColor = ErrorRed,
                                            contentColor = Color.White,
                                        ) {
                                            Text(failedCount.toString())
                                        }
                                    } else if (logs.isNotEmpty()) {
                                        Badge {
                                            Text(logs.size.toString())
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_history),
                                    contentDescription = "Logs",
                                )
                            }
                        },
                        label = { Text("Logs") },
                    )
                }
            },
        ) { innerPadding ->
            when (selectedTab) {
                AppTab.SCHEDULE -> ScheduleTabContent(
                    modifier = Modifier.padding(innerPadding),
                    config = config,
                    onPickFromContacts = {
                        val intent = Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        )
                        contactPickerLauncher.launch(intent)
                    },
                    onAddManualContact = {
                        editingContact = ContactSchedule(
                            hour = config.sharedHour,
                            minute = config.sharedMinute,
                        )
                        showContactDialog = true
                    },
                    onEditContact = { contact ->
                        editingContact = contact
                        showContactDialog = true
                    },
                    onDeleteContact = { contact ->
                        DailyAlarmReceiver.cancelContact(this@MainActivity, contact)
                        updateConfig(
                            config.copy(
                                contacts = config.contacts.filterNot { it.id == contact.id },
                            )
                        )
                        showMessage("Removed ${contact.name.ifBlank { contact.phone }}.")
                    },
                    onToggleContactEnabled = { contact, enabled ->
                        if (!enabled) {
                            DailyAlarmReceiver.cancelContact(this@MainActivity, contact)
                        }
                        val updatedContacts = config.contacts.map {
                            if (it.id == contact.id) it.copy(enabled = enabled) else it
                        }
                        updateConfig(config.copy(contacts = updatedContacts))
                    },
                    onPickContactTime = { contact ->
                        openTimePicker(contact.hour, contact.minute) { h, m ->
                            val updatedContacts = config.contacts.map {
                                if (it.id == contact.id) it.copy(hour = h, minute = m) else it
                            }
                            updateConfig(config.copy(contacts = updatedContacts))
                        }
                    },
                    onModeChange = { mode ->
                        updateConfig(config.copy(scheduleMode = mode))
                    },
                    onPickSharedTime = {
                        openTimePicker(config.sharedHour, config.sharedMinute) { h, m ->
                            updateConfig(config.copy(sharedHour = h, sharedMinute = m))
                        }
                    },
                    onDefaultMessageChange = { message ->
                        updateConfig(
                            config.copy(defaultMessage = message),
                            rescheduleIfActive = false,
                        )
                    },
                    onStartSchedule = {
                        if (hasSmsPermission()) {
                            performStartSchedule(config)
                        } else {
                            pendingAction = PendingSmsAction.START_SCHEDULE
                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                        }
                    },
                    onStopSchedule = {
                        DailyAlarmReceiver.cancelAll(this@MainActivity)
                        updateConfig(
                            config.copy(isScheduleEnabled = false),
                            rescheduleIfActive = false,
                        )
                        showMessage("Daily SMS schedule paused.")
                    },
                    onSendNow = {
                        if (hasSmsPermission()) {
                            performSendNow(config)
                        } else {
                            pendingAction = PendingSmsAction.SEND_NOW
                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                        }
                    },
                )

                AppTab.LOGS -> LogsTabContent(
                    modifier = Modifier.padding(innerPadding),
                    logs = logs,
                    selectedFilter = logFilter,
                    onFilterChange = { logFilter = it },
                    onClearLogs = {
                        ScheduleRepository.clearLogs(this@MainActivity)
                        showMessage("Logs cleared.")
                    },
                )
            }
        }

        if (showContactDialog && editingContact != null) {
            val currentEditing = editingContact!!
            val isExisting = config.contacts.any { it.id == currentEditing.id }
            ContactEditorDialog(
                initialContact = currentEditing,
                isExisting = isExisting,
                showTimePicker = config.scheduleMode == ScheduleMode.UNIQUE_TIME,
                onDismiss = {
                    showContactDialog = false
                    editingContact = null
                },
                onSave = { savedContact ->
                    val duplicate = config.contacts.any {
                        it.id != savedContact.id &&
                            normalizePhone(it.phone) == normalizePhone(savedContact.phone)
                    }
                    if (duplicate) {
                        showMessage("${savedContact.phone} is already in your recipient list.")
                        return@ContactEditorDialog
                    }
                    val updatedList = if (isExisting) {
                        config.contacts.map {
                            if (it.id == savedContact.id) savedContact else it
                        }
                    } else {
                        config.contacts + savedContact
                    }
                    updateConfig(config.copy(contacts = updatedList))
                    showContactDialog = false
                    editingContact = null
                },
            )
        }
    }

    @Composable
    private fun ScheduleTabContent(
        modifier: Modifier = Modifier,
        config: ScheduleConfig,
        onPickFromContacts: () -> Unit,
        onAddManualContact: () -> Unit,
        onEditContact: (ContactSchedule) -> Unit,
        onDeleteContact: (ContactSchedule) -> Unit,
        onToggleContactEnabled: (ContactSchedule, Boolean) -> Unit,
        onPickContactTime: (ContactSchedule) -> Unit,
        onModeChange: (ScheduleMode) -> Unit,
        onPickSharedTime: () -> Unit,
        onDefaultMessageChange: (String) -> Unit,
        onStartSchedule: () -> Unit,
        onStopSchedule: () -> Unit,
        onSendNow: () -> Unit,
    ) {
        val activeContactsCount = config.contacts.count { it.enabled && it.phone.isNotBlank() }

        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Status & Primary Controls Card
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (config.isScheduleEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (config.isScheduleEnabled) {
                                        "Daily SMS Active"
                                    } else {
                                        "Schedule Paused"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (config.isScheduleEnabled) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (config.isScheduleEnabled) {
                                        val timeDesc = if (config.scheduleMode == ScheduleMode.SAME_TIME) {
                                            "at ${formatTime(config.sharedHour, config.sharedMinute)}"
                                        } else {
                                            "using unique times"
                                        }
                                        "Sending to $activeContactsCount active contact(s) $timeDesc."
                                    } else {
                                        "Configure contacts & timing below, then start."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (config.isScheduleEnabled) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = if (config.isScheduleEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                },
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (config.isScheduleEnabled) {
                                            R.drawable.ic_check_circle
                                        } else {
                                            R.drawable.ic_schedule
                                        }
                                    ),
                                    contentDescription = null,
                                    tint = if (config.isScheduleEnabled) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (config.isScheduleEnabled) {
                                OutlinedButton(
                                    onClick = onStopSchedule,
                                    modifier = Modifier.weight(1.15f),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                ) {
                                    Text(
                                        text = "Stop Schedule",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Button(
                                    onClick = onStartSchedule,
                                    modifier = Modifier.weight(1.15f),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = "Start Daily SMS",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            FilledTonalButton(
                                onClick = onSendNow,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_send),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Send Now",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Timing Mode & Shared Time Card
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Sending Time Mode",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )

                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SegmentedButton(
                                selected = config.scheduleMode == ScheduleMode.SAME_TIME,
                                onClick = { onModeChange(ScheduleMode.SAME_TIME) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            ) {
                                Text("Same Time")
                            }
                            SegmentedButton(
                                selected = config.scheduleMode == ScheduleMode.UNIQUE_TIME,
                                onClick = { onModeChange(ScheduleMode.UNIQUE_TIME) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            ) {
                                Text("Unique Time")
                            }
                        }

                        if (config.scheduleMode == ScheduleMode.SAME_TIME) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onPickSharedTime() },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(
                                            text = "Daily broadcast time",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = formatTime(config.sharedHour, config.sharedMinute),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    FilledTonalButton(onClick = onPickSharedTime) {
                                        Text("Change")
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "Each contact below can have its own custom daily sending time.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 3. Default Message Card
            item {
                val smsPartInfo = remember(config.defaultMessage) {
                    if (config.defaultMessage.isEmpty()) {
                        "0 chars • 0 SMS"
                    } else {
                        val calculated = SmsMessage.calculateLength(config.defaultMessage, false)
                        val segments = calculated[0]
                        val charsUsed = calculated[1]
                        "$charsUsed chars • $segments SMS part(s)"
                    }
                }

                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Default Message",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = smsPartInfo,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        OutlinedTextField(
                            value = config.defaultMessage,
                            onValueChange = onDefaultMessageChange,
                            placeholder = { Text("Enter message sent to all contacts...") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 5,
                            shape = RoundedCornerShape(14.dp),
                        )

                        Text(
                            text = "Contacts without a custom message will receive this text.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 4. Recipients Header + Pick / Add Buttons
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Recipients (${config.contacts.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "$activeContactsCount active",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPickFromContacts,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_contacts),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick Contact")
                        }

                        OutlinedButton(
                            onClick = onAddManualContact,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add Number")
                        }
                    }
                }
            }

            // 5. Contacts List or Empty State
            if (config.contacts.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_contacts),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = "No recipients added yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Tap Pick Contact or Add Number to add multiple recipients.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(
                    items = config.contacts,
                    key = { it.id },
                ) { contact ->
                    ContactScheduleCard(
                        contact = contact,
                        isUniqueTimeMode = config.scheduleMode == ScheduleMode.UNIQUE_TIME,
                        onToggleEnabled = { enabled -> onToggleContactEnabled(contact, enabled) },
                        onPickTime = { onPickContactTime(contact) },
                        onEdit = { onEditContact(contact) },
                        onDelete = { onDeleteContact(contact) },
                    )
                }
            }
        }
    }

    @Composable
    private fun ContactScheduleCard(
        contact: ContactSchedule,
        isUniqueTimeMode: Boolean,
        onToggleEnabled: (Boolean) -> Unit,
        onPickTime: () -> Unit,
        onEdit: () -> Unit,
        onDelete: () -> Unit,
    ) {
        val displayTitle = contact.name.ifBlank { contact.phone }
        val initial = displayTitle.firstOrNull()?.uppercaseChar()?.toString() ?: "#"

        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            border = BorderStroke(
                width = 1.dp,
                color = if (contact.enabled) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                },
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(
                                if (contact.enabled) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (contact.enabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (contact.name.isNotBlank()) {
                            Text(
                                text = contact.phone,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = if (contact.customMessage.isNotBlank()) {
                                "Custom: ${contact.customMessage}"
                            } else {
                                "Uses default message"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (contact.customMessage.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Switch(
                        checked = contact.enabled,
                        onCheckedChange = onToggleEnabled,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isUniqueTimeMode) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPickTime() },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_schedule),
                                    contentDescription = "Set time",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = formatTime(contact.hour, contact.minute),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Follows shared time",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = onEdit) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit),
                                contentDescription = "Edit contact",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onDelete) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = "Delete contact",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LogsTabContent(
        modifier: Modifier = Modifier,
        logs: List<SmsLogEntry>,
        selectedFilter: LogFilter,
        onFilterChange: (LogFilter) -> Unit,
        onClearLogs: () -> Unit,
    ) {
        val isDark = isSystemInDarkTheme()
        val totalCount = logs.size
        val successCount = logs.count { it.status == SmsLogStatus.SUCCESS }
        val failedCount = logs.count { it.status == SmsLogStatus.FAILED }

        val filteredLogs = remember(logs, selectedFilter) {
            when (selectedFilter) {
                LogFilter.ALL -> logs
                LogFilter.SUCCESS -> logs.filter { it.status == SmsLogStatus.SUCCESS }
                LogFilter.FAILED -> logs.filter { it.status == SmsLogStatus.FAILED }
            }
        }

        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Stats Summary Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatSummaryCard(
                        modifier = Modifier.weight(1f),
                        label = "Total",
                        count = totalCount,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StatSummaryCard(
                        modifier = Modifier.weight(1f),
                        label = "Success",
                        count = successCount,
                        containerColor = if (isDark) SuccessContainerDark else SuccessContainerLight,
                        contentColor = if (isDark) SuccessGreenDark else SuccessGreen,
                    )
                    StatSummaryCard(
                        modifier = Modifier.weight(1f),
                        label = "Failed",
                        count = failedCount,
                        containerColor = if (isDark) ErrorContainerDark else ErrorContainerLight,
                        contentColor = if (isDark) ErrorRedDark else ErrorRed,
                    )
                }
            }

            // 2. Filter Chips + Clear Button
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedFilter == LogFilter.ALL,
                            onClick = { onFilterChange(LogFilter.ALL) },
                            label = {
                                Text(
                                    text = "All ($totalCount)",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                        FilterChip(
                            selected = selectedFilter == LogFilter.SUCCESS,
                            onClick = { onFilterChange(LogFilter.SUCCESS) },
                            label = {
                                Text(
                                    text = "Success ($successCount)",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                        FilterChip(
                            selected = selectedFilter == LogFilter.FAILED,
                            onClick = { onFilterChange(LogFilter.FAILED) },
                            label = {
                                Text(
                                    text = "Failed ($failedCount)",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }

                    if (logs.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onClearLogs,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "Clear",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // 3. Log Items or Empty State
            if (filteredLogs.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_history),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = if (logs.isEmpty()) {
                                    "No SMS logs recorded yet"
                                } else {
                                    "No logs match this filter"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Every sent SMS and error will appear here with its status.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(
                    items = filteredLogs,
                    key = { it.id },
                ) { entry ->
                    SmsLogCard(entry = entry, isDark = isDark)
                }
            }
        }
    }

    @Composable
    private fun StatSummaryCard(
        modifier: Modifier = Modifier,
        label: String,
        count: Int,
        containerColor: Color,
        contentColor: Color,
    ) {
        Card(
            modifier = modifier,
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = containerColor),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor,
                )
            }
        }
    }

    @Composable
    private fun SmsLogCard(
        entry: SmsLogEntry,
        isDark: Boolean,
    ) {
        val (statusText, statusColor, statusBg, statusIcon) = when (entry.status) {
            SmsLogStatus.SUCCESS -> Quadruple(
                "SUCCESS",
                if (isDark) SuccessGreenDark else SuccessGreen,
                if (isDark) SuccessContainerDark else SuccessContainerLight,
                R.drawable.ic_check_circle,
            )

            SmsLogStatus.FAILED -> Quadruple(
                "FAILED",
                if (isDark) ErrorRedDark else ErrorRed,
                if (isDark) ErrorContainerDark else ErrorContainerLight,
                R.drawable.ic_error,
            )

            SmsLogStatus.SENDING -> Quadruple(
                "SENDING",
                if (isDark) PendingAmberDark else PendingAmber,
                if (isDark) PendingContainerDark else PendingContainerLight,
                R.drawable.ic_schedule,
            )
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.contactName.ifBlank { entry.phone },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.contactName.isNotBlank()) {
                            Text(
                                text = entry.phone,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusBg,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                painter = painterResource(statusIcon),
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                            )
                        }
                    }
                }

                Text(
                    text = entry.messagePreview,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.detail,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = formatTimestamp(entry.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    @Composable
    private fun ContactEditorDialog(
        initialContact: ContactSchedule,
        isExisting: Boolean,
        showTimePicker: Boolean,
        onDismiss: () -> Unit,
        onSave: (ContactSchedule) -> Unit,
    ) {
        var name by remember { mutableStateOf(initialContact.name) }
        var phone by remember { mutableStateOf(initialContact.phone) }
        var customMessage by remember { mutableStateOf(initialContact.customMessage) }
        var hour by remember { mutableIntStateOf(initialContact.hour) }
        var minute by remember { mutableIntStateOf(initialContact.minute) }
        var phoneError by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    text = if (isExisting) "Edit Recipient" else "Add Recipient",
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = {
                            phone = it
                            phoneError = false
                        },
                        label = { Text("Phone number *") },
                        placeholder = { Text("+919876543210") },
                        isError = phoneError,
                        supportingText = if (phoneError) {
                            { Text("Please enter a valid phone number") }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = customMessage,
                        onValueChange = { customMessage = it },
                        label = { Text("Custom message (optional)") },
                        placeholder = { Text("Leave blank to use default message") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (showTimePicker) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    openTimePicker(hour, minute) { h, m ->
                                        hour = h
                                        minute = m
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Unique time",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = formatTime(hour, minute),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedPhone = phone.trim()
                        if (trimmedPhone.isBlank()) {
                            phoneError = true
                            return@Button
                        }
                        onSave(
                            initialContact.copy(
                                name = name.trim(),
                                phone = trimmedPhone,
                                customMessage = customMessage.trim(),
                                hour = hour,
                                minute = minute,
                            )
                        )
                    },
                ) {
                    Text(if (isExisting) "Save" else "Add")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            },
        )
    }

    private fun openTimePicker(
        initialHour: Int,
        initialMinute: Int,
        onSelected: (Int, Int) -> Unit,
    ) {
        TimePickerDialog(
            this,
            { _, selectedHour, selectedMinute ->
                onSelected(selectedHour, selectedMinute)
            },
            initialHour,
            initialMinute,
            false,
        ).show()
    }

    private fun hasSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.SEND_SMS,
        ) == PackageManager.PERMISSION_GRANTED

    private fun extractContactDetails(uri: Uri): Pair<String, String> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        return try {
            contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)?.trim().orEmpty()
                    val number = cursor.getString(1)?.trim().orEmpty()
                    name to number
                } else {
                    "" to ""
                }
            } ?: ("" to "")
        } catch (_: Exception) {
            "" to ""
        }
    }

    private fun normalizePhone(raw: String): String =
        raw.filter { it.isDigit() || it == '+' }

    private fun formatTime(hour: Int, minute: Int): String {
        val displayHour = if (hour % 12 == 0) 12 else hour % 12
        val amPm = if (hour < 12) "AM" else "PM"
        return String.format(Locale.getDefault(), "%02d:%02d %s", displayHour, minute, amPm)
    }

    private fun formatTimestamp(timestampMillis: Long): String {
        val formatter = SimpleDateFormat("MMM dd, hh:mm:ss a", Locale.getDefault())
        return formatter.format(Date(timestampMillis))
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

@Composable
fun AppLogoBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_background),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "App logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Preview(showBackground = true)
@Composable
fun AppLogoPreview() {
    DailySmsReminderTheme {
        Box(
            modifier = Modifier.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            AppLogoBadge(modifier = Modifier.size(120.dp))
        }
    }
}
