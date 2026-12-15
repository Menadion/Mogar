package io.github.menadion.magus

import androidx.compose.ui.res.stringResource
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// Settings, opened by the gear on the map. A full screen. Spec: HANDOFF.md section 7.
// Settings, opened by the gear: the app's own rows, and the version at the bottom. Everything about
// the family and you lives on the family page (FamilyPage), opened from the family name on the map.
@Composable
fun SettingsScreen(onBack: () -> Unit, onKeepRunning: () -> Unit, onTutorial: () -> Unit, onGroupRadius: () -> Unit, reminderCount: Int, onReminders: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var showAbout by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }
    var showWhatsNew by remember { mutableStateOf(false) }
    // Held here, not read from prefs each draw, or the segmented buttons wouldn't move on a tap.
    var consentAllowed by remember { mutableStateOf(Consent.allowed(context)) }
    var autoUpdate by remember { mutableStateOf(AutoUpdate.enabled(context)) }
    var whatsNewPopup by remember { mutableStateOf(WhatsNew.popupEnabled(context)) }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.height(64.dp).padding(start = 4.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back_to_map))
                    }
                    Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium)
                }

                Column(
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Group(stringResource(R.string.appearance)) {
                        ChoiceRow(
                            label = stringResource(R.string.theme),
                            choices = listOf(
                                ThemeSetting.SYSTEM to stringResource(R.string.theme_auto),
                                ThemeSetting.LIGHT to stringResource(R.string.theme_light),
                                ThemeSetting.DARK to stringResource(R.string.theme_dark),
                            ),
                            selected = ThemeSetting.mode,
                            onPick = { ThemeSetting.set(context, it) },
                        )
                    }
                    Group(stringResource(R.string.app)) {
                        NavRow(
                            title = stringResource(R.string.keep_running),
                            subtitle = stringResource(R.string.keep_running_subtitle),
                            icon = {
                                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = colors.primary)
                                    if (!KeepRunning.allDone) UpdateDot(
                                        modifier = Modifier.align(Alignment.TopEnd),
                                        description = stringResource(R.string.keep_running_unfinished),
                                    )
                                }
                            },
                            onClick = onKeepRunning,
                        )
                        Divider()
                        NavRow(
                            title = stringResource(R.string.group_radius),
                            subtitle = GroupRadius.meters.let {
                                if (it == 0) stringResource(R.string.group_radius_overlap) else stringResource(R.string.group_radius_value, it)
                            },
                            icon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = colors.primary) },
                            onClick = onGroupRadius,
                        )
                        Divider()
                        NavRow(
                            title = stringResource(R.string.sharing_reminders),
                            subtitle = if (reminderCount == 0) stringResource(R.string.sharing_reminders_none)
                            else stringResource(R.string.sharing_reminders_count, reminderCount),
                            icon = { Icon(Icons.Default.Notifications, contentDescription = null, tint = colors.primary) },
                            onClick = onReminders,
                        )
                        // The weather switch used to be a row here. It is in the top card now and
                        // the row is gone rather than kept in step with it -- both M's call
                        // (2026-11-16). One state shown in two screens is upkeep for no gain, and
                        // the control it would mirror is one tap away on the map behind this page.
                        Divider()
                        UpdateRow()
                        Divider()
                        // Reopens this version's notes. Hidden when this build has none.
                        if (WhatsNew.hasNotes(context)) {
                            NavRow(
                                title = stringResource(R.string.whats_new),
                                subtitle = stringResource(R.string.whats_new_subtitle, Diagnostics.appVersion(context)),
                                icon = { Icon(Icons.Default.Star, contentDescription = null, tint = colors.primary) },
                                onClick = { showWhatsNew = true },
                            )
                            Divider()
                        }
                        // Whether the notes also pop up by themselves after an update. Off by
                        // default (see WhatsNew.popupEnabled), so this row is how it comes back.
                        // Outside the hasNotes block above: a release with no notes would otherwise
                        // hide the setting, and the state would be unreadable until the next one.
                        ChoiceRow(
                            label = stringResource(R.string.whats_new_popup_row),
                            choices = listOf(
                                "on" to stringResource(R.string.whats_new_popup_on),
                                "off" to stringResource(R.string.whats_new_popup_off),
                            ),
                            selected = if (whatsNewPopup) "on" else "off",
                            onPick = { whatsNewPopup = it == "on"; WhatsNew.setPopup(context, whatsNewPopup) },
                        )
                        Divider()
                        NavRow(
                            title = stringResource(R.string.tutorial),
                            subtitle = stringResource(R.string.tutorial_subtitle),
                            icon = { Text("?", style = MaterialTheme.typography.titleMedium, color = colors.primary) },
                            onClick = onTutorial,
                        )
                        Divider()
                        NavRow(
                            title = stringResource(R.string.about_map),
                            subtitle = stringResource(R.string.about_map_subtitle),
                            icon = { Icon(Icons.Default.Info, contentDescription = null, tint = colors.primary) },
                            onClick = { showAbout = true },
                        )
                        Divider()
                        NavRow(
                            title = stringResource(R.string.feedback),
                            subtitle = stringResource(R.string.feedback_subtitle),
                            icon = { Icon(Icons.Default.Email, contentDescription = null, tint = colors.primary) },
                            onClick = { showFeedback = true },
                        )
                        Divider()
                        // Answered once in a box after setup; this is where it's changed later.
                        // A "no" also deletes what this phone already sent (see Consent).
                        ChoiceRow(
                            label = stringResource(R.string.auto_update_row),
                            choices = listOf(
                                "on" to stringResource(R.string.auto_update_on),
                                "off" to stringResource(R.string.auto_update_off),
                            ),
                            selected = if (autoUpdate) "on" else "off",
                            onPick = { autoUpdate = it == "on"; AutoUpdate.set(context, autoUpdate) },
                        )
                        Divider()
                        ChoiceRow(
                            label = stringResource(R.string.consent_row),
                            choices = listOf(
                                "yes" to stringResource(R.string.consent_yes),
                                "no" to stringResource(R.string.consent_no),
                            ),
                            selected = if (consentAllowed) "yes" else "no",
                            onPick = { consentAllowed = it == "yes"; Consent.set(context, consentAllowed) },
                        )
                    }
                }
                // Under the rows, scrolling with them: pinned to the screen's bottom it sat on the
                // last row once the list outgrew a short screen (Filipino, 2026-09-27).
                Text(
                    stringResource(R.string.version_line, Diagnostics.appVersion(context)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 16.dp),
                )
            }
        }
    }

    if (showAbout) {
        AboutMapDialog(
            onClose = { showAbout = false },
            onOpenStreetMap = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")))
            },
        )
    }
    if (showFeedback) FeedbackDialog(onClose = { showFeedback = false })
    if (showWhatsNew) WhatsNewDialog(onClose = { showWhatsNew = false })
}

// Check for updates: a tap asks GitHub and the subtitle says what it found. A newer Mogar puts the
// red dot on the row's icon and a button under it that walks the update through: Download,
// Downloading… 45%, Install. Install asks once for "Install unknown apps" if the phone hasn't allowed
// it, then Android's installer takes over. Spec: Backlog, "updates", 2026-09-25 and 2026-09-26.
@Composable
fun UpdateRow() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val newer = Updates.newer
    var askPermission by remember { mutableStateOf(false) }
    // Back from Android's "Install unknown apps" page: installs straight away if they turned it on.
    val permissionPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val release = Updates.newer
        if (release != null && Updates.canInstall(context)) Updates.install(context, release)
    }
    val subtitle = when {
        Updates.state == Updates.State.CHECKING -> stringResource(R.string.update_checking)
        newer != null && newer.version == Updates.broken -> stringResource(R.string.update_broken, newer.version)
        newer != null && Updates.download == Updates.Download.FAILED -> stringResource(R.string.update_download_failed)
        newer != null -> stringResource(R.string.update_out, newer.version) + if (newer.notes.isNotBlank()) ": ${newer.notes}" else ""
        Updates.state == Updates.State.CHECKED -> stringResource(R.string.update_latest, Diagnostics.appVersion(context))
        Updates.state == Updates.State.FAILED -> stringResource(R.string.update_failed)
        Updates.state == Updates.State.BUSY -> stringResource(R.string.update_busy)
        else -> stringResource(R.string.update_tap)
    }
    Column {
        NavRow(
            title = stringResource(R.string.check_updates),
            subtitle = subtitle,
            icon = {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = colors.primary)
                    if (newer != null) UpdateDot(modifier = Modifier.align(Alignment.TopEnd))
                }
            },
            onClick = { scope.launch { Updates.check(context) } },
        )
        if (newer != null && newer.version != Updates.broken) {
            val downloading = Updates.download == Updates.Download.DOWNLOADING
            val ready = Updates.isReady(context, newer)
            // Stays enabled while downloading so the percentage reads in full colour; a tap then does nothing.
            Button(
                onClick = {
                    when {
                        downloading -> {}
                        !ready -> Updates.startDownload(context, newer)
                        Updates.canInstall(context) -> Updates.install(context, newer)
                        else -> askPermission = true
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 14.dp),
            ) {
                Text(
                    when {
                        downloading -> stringResource(R.string.update_downloading, Updates.percent)
                        ready -> stringResource(R.string.update_install, newer.version)
                        else -> stringResource(R.string.update_download, newer.version)
                    }
                )
            }
        }
    }

    if (askPermission) {
        AlertDialog(
            onDismissRequest = { askPermission = false },
            title = { Text(stringResource(R.string.install_permission_title)) },
            text = { Text(stringResource(R.string.install_permission_text)) },
            confirmButton = {
                TextButton(onClick = {
                    askPermission = false
                    permissionPage.launch(Updates.permissionPage(context))
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { askPermission = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

// A label over a row of segmented buttons, one of which is selected: the Theme and Language rows.
@Composable
private fun ChoiceRow(label: String, choices: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight),
            color = colors.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            choices.forEachIndexed { index, (value, text) ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = { onPick(value) },
                    // Material's own height is 40 dp, under the 48 dp touch target (as RemindersScreen).
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = choices.size),
                ) { Text(text) }
            }
        }
    }
}

@Composable
fun Group(label: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.primary, modifier = Modifier.padding(start = 8.dp))
        Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
            Column { content() }
        }
    }
}

@Composable
fun ValueRow(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight), color = colors.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun Divider() {
    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh)
}

@Composable
fun NavRow(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    iconBackground: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primaryContainer,
    titleColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, color = colors.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp)) {
        Row(
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(modifier = Modifier.size(40.dp).background(iconBackground, CircleShape), contentAlignment = Alignment.Center) { icon() }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = titleColor)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight), color = colors.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
        }
    }
}

// The map's credit line. OpenStreetMap's licence asks for it to be shown somewhere.
// Spec: HANDOFF.md section 9.
@Composable
fun AboutMapDialog(onClose: () -> Unit, onOpenStreetMap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { Icon(Icons.Default.Info, contentDescription = null, tint = colors.primary) },
        title = { Text(stringResource(R.string.about_map), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center) },
        text = {
            Text(
                stringResource(R.string.about_map_text, java.time.Year.now().value),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton(onClick = onOpenStreetMap) { Text("OpenStreetMap") } },
    )
}
