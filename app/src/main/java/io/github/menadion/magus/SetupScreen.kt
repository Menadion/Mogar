package io.github.menadion.magus

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private enum class SetupMode { START, JOIN, PAIR }

// First open: a name, then one of three choice cards -- start a family, join one with its code,
// or pair this phone to a profile already in a family via a pairing code.
// Spec: HANDOFF.md section 8.
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    // Saveable, so rotating the phone mid-setup keeps what was typed or picked.
    val startPhoto = remember { Family.savedPhoto(context) }
    val startPhotoKey = remember { Photos.key(startPhoto) }
    var name by rememberSaveable { mutableStateOf(Family.savedName(context) ?: "") }
    var phone by rememberSaveable { mutableStateOf(Phone.digits(Family.savedPhone(context))) }
    var photo by rememberSaveable { mutableStateOf(startPhoto) }
    var cropUri by rememberSaveable { mutableStateOf<String?>(null) }
    var familyName by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var pairCode by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(SetupMode.START) } // which choice card is open
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            problem = null
            cropUri = uri.toString()
        }
    }

    // Setup is the root screen, so back has nowhere to step to: it closes the app, and what was typed
    // goes with it. When there is something to lose, ask first (M, 2026-11-23). The name, phone and
    // picture start prefilled from what the phone remembers, so only a change counts as editing.
    val startName = remember { name }
    val startPhone = remember { phone }
    val typedSomething = familyName.isNotBlank() || code.isNotEmpty() || pairCode.isNotEmpty() ||
        name != startName || phone != startPhone || Photos.key(photo) != startPhotoKey
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = typedSomething && !busy && cropUri == null) { confirmLeave = true }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.setup_leave_title)) },
            text = { Text(stringResource(R.string.setup_leave_text)) },
            confirmButton = { TextButton(onClick = { (context as? Activity)?.finish() }) { Text(stringResource(R.string.leave)) } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.setup_leave_stay)) } },
        )
    }

    // Joined, but under another name than they typed. Said here, before the map: the permission
    // questions come up with the map and would cover it (seen 2026-12-26).
    var joinedAs by remember { mutableStateOf<String?>(null) }
    joinedAs?.let { given ->
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(R.string.joined_as_title, given)) },
            text = { Text(stringResource(R.string.joined_as_text, name.trim())) },
            confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.continue_label)) } },
        )
    }

    fun attempt(action: suspend () -> Unit) {
        busy = true
        problem = null
        scope.launch {
            try {
                withTimeout(Family.ANSWER_WITHIN_MS) { action() }
                if (joinedAs == null) onDone()
            } catch (e: TimeoutCancellationException) {
                problem = context.getString(R.string.something_wrong_connection)
            } catch (e: Exception) {
                // Firebase's own words are for programmers ("client is offline", "PERMISSION_DENIED").
                problem = if (e is FirebaseException) context.getString(R.string.something_wrong_connection)
                else e.message ?: context.getString(R.string.something_wrong_try_again)
            } finally {
                busy = false
            }
        }
    }

    // What went wrong, in the open card right above the button that was tapped. Under the cards it was
    // off the screen, and the button looked as if it did nothing (seen 2026-12-24 with an old code).
    val problemLine = @Composable {
        problem?.let { Text(it, color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
            Column(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, top = 40.dp, end = 24.dp, bottom = 28.dp),
            ) {
                Box(
                    modifier = Modifier.size(56.dp).background(colors.primaryContainer, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    MogarSetupMark()
                }
                Text(stringResource(R.string.welcome), style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 16.dp))
                Text(
                    stringResource(R.string.welcome_subtitle),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = MaterialTheme.typography.bodyLarge.fontWeight),
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )

                // Pairing always uses the main phone's picture, name and number, so hide all three
                // while the pairing card is picked (M, 2027-01-01, 4A).
                AnimatedVisibility(visible = mode != SetupMode.PAIR) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(
                                        enabled = !busy,
                                        onClickLabel = stringResource(if (photo == null) R.string.add_picture else R.string.change_picture),
                                    ) {
                                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    }
                                    .semantics { role = Role.Button },
                            ) {
                                Avatar(
                                    state = Markers.State.YOU,
                                    letter = name.trim().take(1).uppercase(),
                                    size = 56.dp,
                                    photo = photo,
                                    you = true,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.your_picture), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(R.string.phone_optional),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            if (photo == null) {
                                FilledTonalButton(
                                    onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.add_picture), textAlign = TextAlign.Center) }
                            }
                        }
                        if (photo != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledTonalButton(
                                    onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.change_picture), textAlign = TextAlign.Center) }
                                TextButton(
                                    onClick = { photo = null },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.remove_picture), color = colors.error) }
                            }
                        }

                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = Family.capMemberName(name, it) },
                            label = { Text(stringResource(R.string.your_name)) },
                            supportingText = { Text(stringResource(R.string.shown_above_dot)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        )

                        // Optional. "+63" is fixed; the person types the ten digits after it (see Phone).
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { phone = Phone.clean(it) },
                            label = { Text(stringResource(R.string.phone_number)) },
                            prefix = { Text(Phone.PREFIX + " ") },
                            supportingText = { Text(stringResource(if (Phone.complete(phone)) R.string.phone_optional else R.string.phone_ten_digits)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }

                Text(stringResource(R.string.your_family), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 20.dp))

                Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChoiceCard(
                        title = stringResource(R.string.start_family),
                        subtitle = stringResource(R.string.start_family_subtitle),
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        selected = mode == SetupMode.START,
                        onSelect = { mode = SetupMode.START; problem = null },
                    ) {
                        OutlinedTextField(
                            value = familyName,
                            onValueChange = { familyName = Family.capFamilyName(familyName, it) },
                            label = { Text(stringResource(R.string.family_name)) },
                            prefix = if (booleanResource(R.bool.family_word_first)) { { Text(stringResource(R.string.family) + " ") } } else null,
                            suffix = if (booleanResource(R.bool.family_word_first)) null else { { Text(stringResource(R.string.family)) } },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        problemLine()
                        Button(
                            onClick = { attempt { Family.create(context, name.trim(), familyName.trim(), Phone.store(phone), photo) } },
                            enabled = !busy && name.isNotBlank() && familyName.isNotBlank() && Phone.complete(phone),
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text(stringResource(R.string.create_family), style = MaterialTheme.typography.titleSmall) }
                    }
                    ChoiceCard(
                        title = stringResource(R.string.join_family),
                        subtitle = stringResource(R.string.join_family_subtitle),
                        icon = { Icon(Icons.Default.Person, contentDescription = null) },
                        selected = mode == SetupMode.JOIN,
                        onSelect = { mode = SetupMode.JOIN; problem = null },
                    ) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = Family.cleanCode(it) },
                            label = { Text(stringResource(R.string.family_code)) },
                            supportingText = { Text(stringResource(R.string.pairing_code_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        problemLine()
                        Button(
                            onClick = {
                                attempt {
                                    val given = Family.join(context, name.trim(), code, Phone.store(phone), photo)
                                    if (given != name.trim()) joinedAs = given
                                }
                            },
                            enabled = !busy && name.isNotBlank() && code.length == 6 && Phone.complete(phone),
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text(stringResource(R.string.join_family_button), style = MaterialTheme.typography.titleSmall) }
                    }
                    ChoiceCard(
                        title = stringResource(R.string.have_pairing_code),
                        subtitle = stringResource(R.string.have_pairing_code_subtitle),
                        icon = { Icon(Icons.Default.Share, contentDescription = null) },
                        selected = mode == SetupMode.PAIR,
                        onSelect = { mode = SetupMode.PAIR; problem = null },
                    ) {
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = Family.cleanCode(it) },
                            label = { Text(stringResource(R.string.pairing_code)) },
                            supportingText = { Text(stringResource(R.string.pairing_code_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        problemLine()
                        Button(
                            onClick = { attempt { Family.redeemPairCode(context, pairCode) } },
                            enabled = !busy && pairCode.length == 6,
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text(stringResource(R.string.pair_device), style = MaterialTheme.typography.titleSmall) }
                    }
                }

                if (busy) Text(stringResource(R.string.working), modifier = Modifier.padding(top = 16.dp), color = colors.onSurfaceVariant)
            }
        }

        cropUri?.let { raw ->
            PhotoCropScreen(
                uri = Uri.parse(raw),
                onCancel = { cropUri = null },
                onSave = { bytes ->
                    photo = bytes
                    cropUri = null
                    problem = null
                },
                onError = { msg ->
                    cropUri = null
                    problem = msg
                },
            )
        }
    }
}

// Mogar's pebble-and-ripple mark (exact geometry from res/drawable/ic_launcher_foreground.xml,
// framed to the central 88 x 88 box) for the Welcome screen's pale-blue tile (M, 2027-01-01, 1A).
@Composable
private fun MogarSetupMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalMogarDark.current
    val pebbleColor = if (dark) colors.onPrimaryContainer else colors.primary
    val rippleColor = if (dark) Color(0xFF8CA4F0) else Color(0xFF6B86DC)
    Canvas(modifier = modifier.size(48.dp)) {
        val u = size.minDimension / 88f
        val pebbleCenter = Offset(size.width / 2f, size.height / 2f - 8.8f * u)
        val pebbleRadius = 12.37f * u
        val rippleRadius = 30f * u
        val stroke = 7.37f * u
        drawArc(
            color = rippleColor,
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(pebbleCenter.x - rippleRadius, pebbleCenter.y - rippleRadius),
            size = Size(rippleRadius * 2f, rippleRadius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Butt),
        )
        drawCircle(
            color = pebbleColor,
            radius = pebbleRadius,
            center = pebbleCenter,
            style = Stroke(width = stroke),
        )
    }
}

// A card that works like a radio button and opens to show its fields when picked.
@Composable
private fun ChoiceCard(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    selected: Boolean,
    onSelect: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onSelect,
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLowest,
        border = if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(if (selected) colors.primaryContainer else colors.surfaceContainerHigh, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalContentColor provides if (selected) colors.primary else colors.onSurfaceVariant,
                    ) { icon() }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight),
                        color = colors.onSurfaceVariant,
                    )
                }
                RadioButton(selected = selected, onClick = null)
            }
            AnimatedVisibility(visible = selected) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
            }
        }
    }
}
