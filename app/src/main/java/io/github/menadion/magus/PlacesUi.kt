package io.github.menadion.magus

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Bottom-panel card shown when a place pin is tapped on the map or picked from See all.
@Composable
fun PlaceCard(
    place: FamilyPlace,
    isMine: Boolean,
    makerName: String?,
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

    val subtitle = when {
        isMine && place.notify -> stringResource(R.string.place_added_by_you_radius, place.radiusMeters)
        isMine -> stringResource(R.string.place_added_by_you_off)
        makerName != null && place.notify -> stringResource(R.string.place_added_by_other_radius, makerName, place.radiusMeters)
        makerName != null -> stringResource(R.string.place_added_by_other, makerName)
        place.notify -> stringResource(R.string.place_radius_m, place.radiusMeters)
        else -> stringResource(R.string.place_notifications_off)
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

// Non-interactive teardrop crosshair hovering above the center of the visible map while choosing a
// spot via the "Add place" button (7A). Its sharp tip lands on the exact map coordinate underneath.
@Composable
fun PlaceCrosshairOverlay(modifier: Modifier = Modifier) {
    val pinColor = Color(PlaceSwatch.SLATE.argb)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(width = 44.dp, height = 88.dp)) {
            val cx = size.width / 2f
            val tipY = size.height / 2f
            // Ground dot / shadow right on the exact coordinate.
            drawCircle(Color(0x40000000), radius = 6.dp.toPx(), center = Offset(cx, tipY))
            drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(cx, tipY))

            val radius = 15.dp.toPx()
            val height = 38.dp.toPx()
            val bulbCy = tipY - height + radius
            val path = Path().apply {
                moveTo(cx, tipY)
                cubicTo(cx - radius * 0.25f, tipY - radius * 0.45f, cx - radius, bulbCy + radius * 0.65f, cx - radius, bulbCy)
                cubicTo(cx - radius, bulbCy - radius * 0.60f, cx - radius * 0.58f, bulbCy - radius, cx, bulbCy - radius)
                cubicTo(cx + radius * 0.58f, bulbCy - radius, cx + radius, bulbCy - radius * 0.60f, cx + radius, bulbCy)
                cubicTo(cx + radius, bulbCy + radius * 0.65f, cx + radius * 0.25f, tipY - radius * 0.45f, cx, tipY)
                close()
            }
            drawPath(path, Color.White, style = Stroke(width = 5.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
            drawPath(path, pinColor)
            drawCircle(Color.White, radius = 5.dp.toPx(), center = Offset(cx, bulbCy))
        }
    }
}

// Bottom confirmation bar shown alongside PlaceCrosshairOverlay (7A).
@Composable
fun PlaceSpotBar(
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = BOX_CORNER.dp, topEnd = BOX_CORNER.dp),
        color = colors.surfaceContainerLowest,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.place_move_map_hint),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
                Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.place_here))
                }
            }
        }
    }
}

// Dialog for creating or editing a labelled place pin.
@Composable
fun PlaceEditorDialog(
    existing: FamilyPlace?,
    initialLat: Double,
    initialLng: Double,
    onSaved: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val startName = existing?.name ?: ""
    val startIcon = existing?.icon?.key ?: PlaceIcon.HOME.key
    val startColor = existing?.swatch?.hex ?: PlaceSwatch.SLATE.hex
    val startNotify = existing?.notify ?: true
    val startRadius = existing?.radiusMeters ?: Places.RADIUS_DEFAULT

    var name by rememberSaveable(existing?.id, initialLat, initialLng) { mutableStateOf(startName) }
    var iconKey by rememberSaveable(existing?.id, initialLat, initialLng) { mutableStateOf(startIcon) }
    var colorHex by rememberSaveable(existing?.id, initialLat, initialLng) { mutableStateOf(startColor) }
    var notify by rememberSaveable(existing?.id, initialLat, initialLng) { mutableStateOf(startNotify) }
    var radius by rememberSaveable(existing?.id, initialLat, initialLng) { mutableIntStateOf(startRadius) }
    var radiusText by rememberSaveable(existing?.id, initialLat, initialLng) { mutableStateOf(startRadius.toString()) }

    var saving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val selectedIcon = PlaceIcon.fromKey(iconKey)
    val selectedSwatch = PlaceSwatch.fromHex(colorHex)
    val cleanedName = Places.cleanName(name)
    val changed = name != startName ||
        iconKey != startIcon ||
        !colorHex.equals(startColor, ignoreCase = true) ||
        notify != startNotify ||
        radius != startRadius

    fun cancel() {
        if (saving) return
        if (changed) confirmDiscard = true else onClose()
    }

    Dialog(onDismissRequest = ::cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerHigh,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp).widthIn(max = 420.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Header with live icon + color preview
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(Color(selectedSwatch.argb), RoundedCornerShape(12.dp))
                            .border(2.dp, Color.White, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlaceIconGlyph(selectedIcon, Color.White, Modifier.size(24.dp))
                    }
                    Text(
                        stringResource(if (existing == null) R.string.place_new_title else R.string.place_edit_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }

                // Scrollable body so landscape / large font scales never hide Save
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { typed ->
                            if (typed.length <= Places.NAME_MAX) {
                                name = typed
                                errorText = null
                            }
                        },
                        singleLine = true,
                        label = { Text(stringResource(R.string.place_name_label)) },
                        placeholder = { Text(stringResource(R.string.place_name_hint)) },
                        supportingText = { Text("${name.trim().length}/${Places.NAME_MAX}") },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Icon grid: 3 rows x 4 columns (12 approved icons)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.place_icon_section),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                        for (rowItems in PlaceIcon.entries.chunked(4)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (item in rowItems) {
                                    val active = item == selectedIcon
                                    val itemLabel = stringResource(item.labelRes)
                                    Surface(
                                        onClick = { iconKey = item.key },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (active) Color(selectedSwatch.argb) else colors.surfaceContainerLowest,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 54.dp)
                                            .semantics {
                                                role = Role.RadioButton
                                                selected = active
                                                contentDescription = itemLabel
                                            },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            PlaceIconGlyph(
                                                icon = item,
                                                tint = if (active) Color.White else colors.onSurface,
                                                modifier = Modifier.size(20.dp),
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

                    // Color swatches: 8 approved high-contrast colors
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.place_color_section),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                        for (rowSwatches in PlaceSwatch.entries.chunked(4)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                for (sw in rowSwatches) {
                                    val active = sw == selectedSwatch
                                    val swLabel = stringResource(sw.labelRes)
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable { colorHex = sw.hex }
                                            .semantics {
                                                role = Role.RadioButton
                                                selected = active
                                                contentDescription = swLabel
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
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
                    }

                    // Notify on arrival switch
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { notify = !notify }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.place_notify_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.place_notify_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(checked = notify, onCheckedChange = { notify = it })
                    }

                    // Reach radius (shown while notifications are enabled)
                    if (notify) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                stringResource(R.string.place_radius_label, radius),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val sliderDesc = stringResource(R.string.place_reach_radius)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Slider(
                                    value = radius.toFloat(),
                                    onValueChange = {
                                        val snapped = Places.clampRadius(it.roundToInt())
                                        radius = snapped
                                        radiusText = snapped.toString()
                                    },
                                    valueRange = Places.RADIUS_MIN.toFloat()..Places.RADIUS_MAX.toFloat(),
                                    modifier = Modifier.weight(1f).semantics { contentDescription = sliderDesc },
                                )
                                OutlinedTextField(
                                    value = radiusText,
                                    onValueChange = { typed ->
                                        val digits = typed.filter { it.isDigit() }.take(3)
                                        radiusText = digits
                                        digits.toIntOrNull()?.let { n ->
                                            radius = Places.clampRadius(n)
                                        }
                                    },
                                    singleLine = true,
                                    suffix = { Text("m") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(104.dp),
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

                    errorText?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                }

                // Sticky footer
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = ::cancel, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.cancel))
                    }
                    Button(
                        enabled = !saving && cleanedName.isNotEmpty() && (!notify || radiusText.isNotEmpty()),
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            saving = true
                            errorText = null
                            val saveRadius = if (notify) Places.clampRadius(radiusText.toIntOrNull() ?: radius) else radius
                            scope.launch {
                                runCatching {
                                    Places.save(
                                        context = context,
                                        id = existing?.id,
                                        name = cleanedName,
                                        lat = existing?.lat ?: initialLat,
                                        lng = existing?.lng ?: initialLng,
                                        radiusMeters = saveRadius,
                                        iconKey = iconKey,
                                        colorHex = colorHex,
                                        notify = notify,
                                    )
                                }.onSuccess { savedId ->
                                    saving = false
                                    onSaved(savedId)
                                }.onFailure {
                                    saving = false
                                    errorText = context.getString(R.string.something_wrong_connection)
                                }
                            }
                        },
                    ) {
                        Text(stringResource(if (saving) R.string.saving else R.string.save))
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.group_radius_discard_title)) },
            text = { Text(stringResource(R.string.place_discard_text)) },
            confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.group_radius_discard)) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.group_radius_keep)) } },
        )
    }
}
