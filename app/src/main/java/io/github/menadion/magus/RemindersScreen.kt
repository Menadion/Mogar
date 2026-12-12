package io.github.menadion.magus

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

// What survives a rotation while the editor is open (the catalogue's "preserve screen state"). The
// open rule goes through SharingReminders' own text form, so there is one format and no second one
// to keep in step; the chosen days go as their day numbers. An empty string stands for "no editor".
private val editingSaver = Saver<ReminderRule?, String>(
    save = { rule -> if (rule == null) "" else SharingReminders.encode(listOf(rule)) },
    restore = { text -> SharingReminders.decode(text).firstOrNull() },
)
private val daysSaver = Saver<Set<DayOfWeek>, ArrayList<Int>>(
    save = { days -> ArrayList(days.map { it.value }) },
    restore = { values -> values.map { DayOfWeek.of(it) }.toSet() },
)

// Sharing reminders, set from Settings (M, 2026-11-27): a list of rules, each one a time, some days
// and "turn on" or "turn off". Every change goes through SharingReminders.saveRules, which also
// re-arms the alarm, so nothing here touches the alarm itself.
@Composable
fun RemindersScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var rules by remember { mutableStateOf(SharingReminders.rules(context)) }
    // The rule open in the editor: an existing one, or a fresh one with the next free id.
    var editing by rememberSaveable(stateSaver = editingSaver) { mutableStateOf<ReminderRule?>(null) }
    var notificationsOn by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }

    // Back from Android's notification settings: the answer may have changed while this was open.
    DisposableEffect(context) {
        val lifecycle = (context as ComponentActivity).lifecycle
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }

    fun save(next: List<ReminderRule>) {
        rules = next
        SharingReminders.saveRules(context, next)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.height(64.dp).padding(start = 4.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back_to_settings))
                    }
                    Text(stringResource(R.string.sharing_reminders), style = MaterialTheme.typography.headlineMedium)
                }

                Column(
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        stringResource(R.string.reminders_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )

                    if (!notificationsOn) {
                        Surface(shape = MaterialTheme.shapes.medium, color = colors.errorContainer, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(R.string.reminders_notifications_off),
                                    color = colors.onErrorContainer,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                TextButton(onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                                    )
                                }) { Text(stringResource(R.string.reminders_open_notification_settings)) }
                            }
                        }
                    }

                    if (rules.isNotEmpty()) {
                        Group(stringResource(R.string.reminders_list)) {
                            rules.forEachIndexed { index, rule ->
                                if (index > 0) Divider()
                                Surface(
                                    onClick = { editing = rule },
                                    color = colors.surfaceContainerLowest,
                                    modifier = Modifier.fillMaxWidth().semantics { role = Role.Button },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Icon(Icons.Default.Notifications, contentDescription = null, tint = colors.primary)
                                        Column(modifier = Modifier.weight(1f)) {
                                            val title = if (rule.label.isNotBlank()) {
                                                stringResource(
                                                    if (rule.action == ReminderAction.ON) R.string.reminder_row_on_labeled else R.string.reminder_row_off_labeled,
                                                    timeText(rule.hour, rule.minute),
                                                    rule.label,
                                                )
                                            } else {
                                                stringResource(
                                                    if (rule.action == ReminderAction.ON) R.string.reminder_row_on else R.string.reminder_row_off,
                                                    timeText(rule.hour, rule.minute),
                                                )
                                            }
                                            Text(title, style = MaterialTheme.typography.titleSmall)
                                            Text(daysText(rule.days), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = { editing = ReminderRule(SharingReminders.nextId(rules), 9, 0, DayOfWeek.values().toSet(), ReminderAction.ON) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.reminders_add)) }
                }
            }
        }
    }

    editing?.let { rule ->
        val exists = rules.any { it.id == rule.id }
        ReminderEditor(
            start = rule,
            canDelete = exists,
            onSave = { made ->
                save(if (exists) rules.map { if (it.id == made.id) made else it } else rules + made)
                editing = null
            },
            onDelete = {
                save(rules.filter { it.id != rule.id })
                editing = null
            },
            onClose = { editing = null },
        )
    }
}

// The editor for one rule: the time, the days, and what the reminder asks for.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderEditor(
    start: ReminderRule,
    canDelete: Boolean,
    onSave: (ReminderRule) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val time = rememberTimePickerState(start.hour, start.minute, DateFormat.is24HourFormat(context))
    var days by rememberSaveable(stateSaver = daysSaver) { mutableStateOf(start.days) }
    var action by rememberSaveable { mutableStateOf(start.action) }
    var label by rememberSaveable { mutableStateOf(start.label) }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(if (canDelete) R.string.reminders_edit else R.string.reminders_add)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf(ReminderAction.ON to R.string.reminders_action_on, ReminderAction.OFF to R.string.reminders_action_off)
                        .forEachIndexed { index, (value, labelRes) ->
                            SegmentedButton(
                                selected = action == value,
                                onClick = { action = value },
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                            ) { Text(stringResource(labelRes)) }
                        }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = SharingReminders.capLabel(label, it) },
                    label = { Text(stringResource(R.string.reminder_label)) },
                    supportingText = { Text(stringResource(R.string.reminder_label_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = time) }
                // One row of seven round letters, filled when picked (M's pick, 2026-12-02): the chips
                // before this wrapped onto a second line and grew a tick when picked, so the row
                // jumped about. Each letter is a 48 dp tall target; screen readers get the full name.
                Row(modifier = Modifier.fillMaxWidth()) {
                    DayOfWeek.values().forEach { day ->
                        val on = day in days
                        val name = day.getDisplayName(TextStyle.FULL, Locale.getDefault())
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .toggleable(
                                    value = on,
                                    interactionSource = null,
                                    indication = ripple(bounded = false, radius = 22.dp),
                                    role = Role.Checkbox,
                                    onValueChange = { days = if (it) days + day else days - day },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .widthIn(max = 40.dp)
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(if (on) colors.primary else Color.Transparent, CircleShape)
                                    .border(1.dp, if (on) colors.primary else colors.outline, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    day.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (on) colors.onPrimary else colors.onSurface,
                                    // The toggle merges this up, so the name sits with its ticked state.
                                    modifier = Modifier.clearAndSetSemantics { contentDescription = name },
                                )
                            }
                        }
                    }
                }
                if (days.isEmpty()) {
                    Text(
                        stringResource(R.string.reminders_pick_a_day),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = days.isNotEmpty(),
                onClick = { onSave(ReminderRule(start.id, time.hour, time.minute, days, action, label.trim())) },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canDelete) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = colors.error) }
                TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

private fun timeText(hour: Int, minute: Int): String =
    LocalTime.of(hour, minute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

// "Every day", or the days in week order: "Mon, Wed, Fri".
@Composable
private fun daysText(days: Set<DayOfWeek>): String = when {
    days.size == 7 -> stringResource(R.string.reminders_every_day)
    days.isEmpty() -> stringResource(R.string.reminders_no_days)
    else -> DayOfWeek.values().filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}
