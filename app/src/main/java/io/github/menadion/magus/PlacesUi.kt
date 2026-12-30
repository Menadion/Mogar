package io.github.menadion.magus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Bottom-panel card shown when a place pin is tapped on the map or picked from See all.
@Composable
fun PlaceCard(
    place: FamilyPlace,
    isMine: Boolean,
    makerName: String?,
    occupantCount: Int = 0,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val baseSubtitle = when {
        isMine && place.notify -> stringResource(R.string.place_added_by_you_radius, place.radiusMeters)
        isMine -> stringResource(R.string.place_added_by_you_off)
        makerName != null && place.notify -> stringResource(R.string.place_added_by_other_radius, makerName, place.radiusMeters)
        makerName != null -> stringResource(R.string.place_added_by_other, makerName)
        place.notify -> stringResource(R.string.place_radius_m, place.radiusMeters)
        else -> stringResource(R.string.place_notifications_off)
    }
    val subtitle = when {
        occupantCount == 1 -> stringResource(R.string.place_here_one, baseSubtitle)
        occupantCount > 1 -> stringResource(R.string.place_here_many, occupantCount, baseSubtitle)
        else -> baseSubtitle
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, top = 4.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(Color(place.swatch.argb), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PlaceIconGlyph(place.icon, Color.White, Modifier.size(26.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    place.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Box(modifier = Modifier.size(48.dp).background(colors.surfaceContainerHigh, CircleShape)) {
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = colors.onSurface)
                }
            }
        }

        if (isMine) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = onEdit,
                    enabled = !deleting,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.place_edit))
                }
                OutlinedButton(
                    onClick = { errorText = null; confirmDelete = true },
                    enabled = !deleting,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(if (deleting) R.string.place_deleting else R.string.delete))
                }
            }
        }

        errorText?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { if (!deleting) confirmDelete = false },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.place_delete_title, place.name)) },
            text = { Text(stringResource(R.string.place_delete_text)) },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        scope.launch {
                            runCatching { Places.delete(context, place.id) }
                                .onSuccess {
                                    deleting = false
                                    confirmDelete = false
                                    onDeleted()
                                }
                                .onFailure {
                                    deleting = false
                                    confirmDelete = false
                                    errorText = context.getString(R.string.something_wrong_connection)
                                }
                        }
                    },
                ) {
                    Text(
                        stringResource(if (deleting) R.string.place_deleting else R.string.delete),
                        color = colors.error,
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

// Compact row used inside the See all sheet's Places section.
@Composable
fun PlaceListRow(
    place: FamilyPlace,
    subtitle: String,
    onPick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onPick,
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(Color(place.swatch.argb), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PlaceIconGlyph(place.icon, Color.White, Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    place.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

// Floating hint pill under the top bar while editing a place on the real main map (1A).
@Composable
fun PlaceMoveHintPill(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
        shadowElevation = 3.dp,
    ) {
        Text(
            stringResource(R.string.place_tap_map_to_move),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

// Bottom-sheet editor (Option A + 1A): keeps the real main map visible above the sheet so name,
// icon, color, notify switch, and reach radius preview live over real streets.
@Composable
fun PlaceEditorSheet(
    isEditing: Boolean,
    name: String,
    onNameChange: (String) -> Unit,
    iconKey: String,
    onIconChange: (String) -> Unit,
    colorHex: String,
    onColorChange: (String) -> Unit,
    notify: Boolean,
    onNotifyChange: (Boolean) -> Unit,
    radius: Int,
    onRadiusChange: (Int) -> Unit,
    saving: Boolean,
    errorText: String?,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.48f).dp
    val selectedIcon = PlaceIcon.fromKey(iconKey)
    val selectedSwatch = PlaceSwatch.fromHex(colorHex)
    val cleanedName = Places.cleanName(name)

    var radiusText by remember { mutableStateOf(radius.toString()) }
    LaunchedEffect(radius) {
        if (radiusText.toIntOrNull()?.let { Places.clampRadius(it) } != radius && radiusText.isNotEmpty()) {
            radiusText = radius.toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxSheetHeight)
            .imePadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Sticky header keeps Cancel / Save one tap away even with the keyboard open.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(Color(selectedSwatch.argb), RoundedCornerShape(10.dp))
                    .border(1.5.dp, Color.White, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PlaceIconGlyph(selectedIcon, Color.White, Modifier.size(20.dp))
            }
            Text(
                stringResource(if (isEditing) R.string.place_edit_title else R.string.place_new_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onCancel, enabled = !saving, modifier = Modifier.heightIn(min = 44.dp)) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                onClick = onSave,
                enabled = !saving && cleanedName.isNotEmpty() && (!notify || radiusText.isNotEmpty()),
                modifier = Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Text(stringResource(if (saving) R.string.saving else R.string.save))
            }
        }

        // Scrollable controls ordered with map-linked inputs right at the top.
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { typed ->
                    if (typed.length <= Places.NAME_MAX) onNameChange(typed)
                },
                singleLine = true,
                label = { Text(stringResource(R.string.place_name_label)) },
                placeholder = { Text(stringResource(R.string.place_name_hint)) },
                trailingIcon = {
                    Text(
                        "${name.trim().length}/${Places.NAME_MAX}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            // Notify on arrival switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onNotifyChange(!notify) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.place_notify_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.place_notify_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(checked = notify, onCheckedChange = onNotifyChange)
            }

            // Live reach radius slider + number box
            if (notify) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.place_radius_label, radius),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    val sliderDesc = stringResource(R.string.place_reach_radius)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Slider(
                            value = radius.toFloat(),
                            onValueChange = {
                                val snapped = Places.clampRadius(it.roundToInt())
                                radiusText = snapped.toString()
                                onRadiusChange(snapped)
                            },
                            valueRange = Places.RADIUS_MIN.toFloat()..Places.RADIUS_MAX.toFloat(),
                            modifier = Modifier.weight(1f).semantics { contentDescription = sliderDesc },
                        )
                        OutlinedTextField(
                            value = radiusText,
                            onValueChange = { typed ->
                                val digits = typed.filter { it.isDigit() }.take(3)
                                radiusText = digits
                                digits.toIntOrNull()?.let { n -> onRadiusChange(Places.clampRadius(n)) }
                            },
                            singleLine = true,
                            suffix = { Text("m") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(96.dp),
                        )
                    }
                    val parsed = radiusText.toIntOrNull()
                    if (parsed != null && parsed !in Places.RADIUS_MIN..Places.RADIUS_MAX) {
                        Text(
                            stringResource(R.string.place_radius_range_hint, Places.RADIUS_MIN, Places.RADIUS_MAX),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            // Single compact row of all 8 approved high-contrast color swatches
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.place_color_section),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (sw in PlaceSwatch.entries) {
                        val active = sw == selectedSwatch
                        val swLabel = stringResource(sw.labelRes)
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { onColorChange(sw.hex) }
                                .semantics {
                                    role = Role.RadioButton
                                    selected = active
                                    contentDescription = swLabel
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .then(
                                        if (active) Modifier
                                            .border(2.5.dp, colors.primary, CircleShape)
                                            .padding(3.dp)
                                        else Modifier
                                    )
                                    .background(Color(sw.argb), CircleShape)
                            )
                        }
                    }
                }
            }

            // 3 x 4 icon grid (12 approved icons)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.place_icon_section),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                for (rowItems in PlaceIcon.entries.chunked(4)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (item in rowItems) {
                            val active = item == selectedIcon
                            val itemLabel = stringResource(item.labelRes)
                            Surface(
                                onClick = { onIconChange(item.key) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) Color(selectedSwatch.argb) else colors.surfaceContainerHigh,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics {
                                        role = Role.RadioButton
                                        selected = active
                                        contentDescription = itemLabel
                                    },
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    PlaceIconGlyph(
                                        icon = item,
                                        tint = if (active) Color.White else colors.onSurface,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        itemLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (active) Color.White else colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            errorText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
        }
    }
}
