package io.github.menadion.magus

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseException
import kotlinx.coroutines.delay
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

// The family page, opened by tapping the family name on the map. Laid out like Messenger's group
// page, which the family already knows: the name and code, the members, you, and Leave at the bottom.
@Composable
fun FamilyPage(
    code: String, // the one that lets someone in now (Family.joinCode)
    isCreator: Boolean, // may rename the family, change its code and remove people
    people: List<Person>,
    now: Long,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
    onLeft: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var familyName by remember { mutableStateOf(Family.savedFamilyName(context) ?: "") }
    var myName by remember { mutableStateOf(Family.savedName(context) ?: "") }
    var editFamilyName by remember { mutableStateOf(false) }
    var editMyName by remember { mutableStateOf(false) }
    var myPhone by remember { mutableStateOf(Family.savedPhone(context)) }
    var editMyPhone by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmChange by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Person?>(null) }
    var newCode by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Any save here sets busy; only a picture on its way may say "Uploading".
    var uploading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var cropUri by rememberSaveable { mutableStateOf<String?>(null) }
    // The pairing state is saveable: a code on screen is what the other phone is typing, so a rotation
    // must not lose it. generatePairCode runs on the button tap, so a restored dialog never mints a second.
    var pairStep by rememberSaveable { mutableStateOf<PairStep?>(null) }
    var pairCode by rememberSaveable { mutableStateOf<String?>(null) }
    var enterPairCode by rememberSaveable { mutableStateOf("") }
    // A rotation that cut off a code still being made leaves the dialog open with no code: step back.
    LaunchedEffect(Unit) { if (pairStep == PairStep.SHOW && pairCode == null) pairStep = PairStep.CHOOSE }
    val me = people.firstOrNull { it.isYou }
    // Unpairing, from the list below, gives this phone a name of its own.
    LaunchedEffect(me?.member?.name) { myName = Family.savedName(context) ?: "" }
    val myPhoto = me?.member?.photo

    fun attempt(action: suspend () -> Unit) {
        busy = true
        problem = null
        scope.launch {
            try {
                withTimeout(Family.ANSWER_WITHIN_MS) { action() }
            } catch (e: TimeoutCancellationException) {
                problem = context.getString(R.string.something_wrong_connection)
            } catch (e: Exception) {
                // Firebase's own words are for programmers ("Failed to get document from server").
                problem = e.message?.takeIf { e !is FirebaseException } ?: context.getString(R.string.something_wrong_connection)
            } finally {
                busy = false
            }
        }
    }

    // Android's own picker: no gallery permission needed. Opens the framing step before uploading.
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            problem = null
            cropUri = uri.toString()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier.height(64.dp).padding(start = 4.dp, end = 16.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back_to_map))
                }
                Text(stringResource(R.string.family), style = MaterialTheme.typography.headlineMedium)
            }

            // The name and the code, centred like a group's header.
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Family.familyLabel(context, familyName),
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center,
                    )
                    if (isCreator) {
                        IconButton(onClick = { editFamilyName = true }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.change_family_name), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                CopyCode(code, stringResource(R.string.code_hint))
                if (isCreator) {
                    TextButton(onClick = { confirmChange = true }, enabled = !busy) { Text(stringResource(R.string.change_code)) }
                }
            }

            Column(
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // The list box is a fixed share of the screen, so You and Leave sit in the same place
                // whether the family has one member or ten; past about four people it scrolls inside.
                val listMax = (LocalConfiguration.current.screenHeightDp * 0.38f).dp
                val memberCount = groupPeople(people, now).size
                Group(if (memberCount == 1) stringResource(R.string.members) else stringResource(R.string.members_count, memberCount)) {
                    LazyColumn(
                        modifier = Modifier.height(listMax),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groupedPeopleItems(people, now, onPick, onRemove = if (isCreator) { { removing = it } } else null)
                    }
                }

                Group(stringResource(R.string.you)) {
                    Row(
                        modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Avatar(me?.state(now) ?: Markers.State.YOU, me?.letter ?: myName.take(1).uppercase(), 56.dp, photo = myPhoto, you = true)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(myName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.shown_above_dot),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight),
                                color = colors.onSurfaceVariant,
                            )
                            // The number the family sees, or an invitation to add one. Tap to change.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .heightIn(min = 48.dp)
                                    .clickable(onClickLabel = stringResource(R.string.change_number)) { editMyPhone = true }
                                    .semantics { role = Role.Button }
                                    .padding(vertical = 4.dp),
                            ) {
                                Text(
                                    myPhone?.let { Phone.display(it) } ?: stringResource(R.string.add_number),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.primary,
                                )
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.change_number),
                                    tint = colors.primary,
                                    modifier = Modifier.padding(start = 6.dp).size(16.dp),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.padding(start = 20.dp, end = 16.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Equal widths, so a longer language (Filipino) wraps both the same way.
                        FilledTonalButton(onClick = { editMyName = true }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.change_name), textAlign = TextAlign.Center)
                        }
                        FilledTonalButton(
                            onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(if (uploading) R.string.uploading_picture else R.string.change_picture), textAlign = TextAlign.Center) }
                    }
                    if (myPhoto != null) {
                        TextButton(
                            onClick = { attempt { Family.setPhoto(context, null) } },
                            enabled = !busy,
                            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                        ) { Text(stringResource(R.string.remove_picture), color = colors.error) }
                    }
                    NavRow(
                        title = stringResource(R.string.pair_device),
                        subtitle = stringResource(R.string.pair_device_subtitle),
                        icon = { Icon(Icons.Default.Share, contentDescription = null, tint = colors.onSurfaceVariant) },
                        iconBackground = colors.surfaceContainerHigh,
                        onClick = { pairStep = PairStep.CHOOSE },
                    )
                }

                Group(stringResource(R.string.leave)) {
                    NavRow(
                        title = stringResource(R.string.leave_family),
                        subtitle = stringResource(R.string.leave_family_subtitle),
                        icon = { Icon(Icons.Default.ExitToApp, contentDescription = null, tint = colors.error) },
                        iconBackground = colors.surfaceContainerHigh,
                        titleColor = colors.error,
                        onClick = { confirmLeave = true },
                    )
                }
                problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(horizontal = 8.dp)) }
            }
        }
        }

        cropUri?.let { raw ->
            PhotoCropScreen(
                uri = Uri.parse(raw),
                onCancel = { cropUri = null },
                onSave = { bytes ->
                    cropUri = null
                    attempt {
                        uploading = true
                        try {
                            Family.setPhoto(context, bytes)
                        } finally {
                            uploading = false
                        }
                    }
                },
                onError = { msg ->
                    cropUri = null
                    problem = msg
                },
            )
        }
    }

    if (editFamilyName) {
        NameDialog(
            title = stringResource(R.string.family_name),
            initial = familyName,
            familyWord = stringResource(R.string.family),
            busy = busy,
            problem = problem,
            onDismiss = { editFamilyName = false; problem = null },
            onSave = { newName ->
                attempt {
                    Family.renameFamily(context, newName)
                    familyName = newName
                    editFamilyName = false
                }
            },
        )
    }

    if (editMyName) {
        NameDialog(
            title = stringResource(R.string.your_name),
            initial = myName,
            busy = busy,
            problem = problem,
            onDismiss = { editMyName = false; problem = null },
            onSave = { newName ->
                attempt {
                    Family.rename(context, newName)
                    myName = newName
                    editMyName = false
                }
            },
        )
    }

    if (editMyPhone) {
        NumberDialog(
            initial = myPhone,
            busy = busy,
            problem = problem,
            onDismiss = { editMyPhone = false; problem = null },
            onSave = { newPhone ->
                attempt {
                    Family.setPhone(context, newPhone)
                    myPhone = newPhone
                    editMyPhone = false
                }
            },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { if (!busy) { confirmLeave = false; problem = null } },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            icon = { Icon(Icons.Default.ExitToApp, contentDescription = null, tint = colors.error) },
            title = { Text(stringResource(R.string.leave_family_q, Family.familyLabel(context)), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center) },
            text = {
                Column {
                    Text(
                        if (people.none { !it.isYou }) stringResource(R.string.leave_family_last_text, Family.familyLabel(context))
                        else stringResource(R.string.leave_family_text, code),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                    problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        attempt {
                            ShareService.stop(context)
                            try {
                                Family.leave(context)
                            } catch (e: Exception) {
                                // Still in the family, so still sharing, if they were.
                                ShareService.start(context)
                                throw e
                            }
                            confirmLeave = false
                            onLeft()
                        }
                    },
                ) { Text(stringResource(if (busy) R.string.leaving else R.string.leave), color = colors.error) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmLeave = false; problem = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // Changing the code, alone or by removing someone: ask, then show the new one.
    if (confirmChange || removing != null) {
        val person = removing
        // A phone of my own profile, not a person (see onRemove in groupedPeopleItems).
        val aPhone = person != null && (person.name.isBlank() ||
            person.member.personId != null && person.member.personId == me?.member?.personId)
        fun dismiss() { confirmChange = false; removing = null; problem = null }
        AlertDialog(
            onDismissRequest = { if (!busy) dismiss() },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = {
                Text(
                    when {
                        person == null -> stringResource(R.string.change_code_q)
                        aPhone -> stringResource(R.string.remove_phone_q)
                        else -> stringResource(R.string.remove_person_q, person.name)
                    },
                    style = MaterialTheme.typography.headlineMedium,
                )
            },
            text = {
                Column {
                    Text(
                        stringResource(
                            when {
                                person == null -> R.string.change_code_text
                                aPhone -> R.string.remove_phone_text
                                else -> R.string.remove_person_text
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                    problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        attempt {
                            newCode = Family.changeCode(context, removing = person?.uid)
                            dismiss()
                        }
                    },
                ) {
                    if (person == null) Text(stringResource(if (busy) R.string.working else R.string.change_code))
                    else Text(stringResource(if (busy) R.string.removing else R.string.remove), color = colors.error)
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { dismiss() }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    newCode?.let { fresh ->
        AlertDialog(
            onDismissRequest = { newCode = null },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.new_code_title), style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    CopyCode(fresh, stringResource(R.string.new_code_text))
                }
            },
            confirmButton = { TextButton(onClick = { newCode = null }) { Text(stringResource(R.string.close)) } },
        )
    }

    if (pairStep == PairStep.CHOOSE) {
        AlertDialog(
            onDismissRequest = { pairStep = null },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.pair_device), style = MaterialTheme.typography.headlineMedium) },
            text = { Text(stringResource(R.string.pair_device_subtitle), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant) },
            confirmButton = {
                TextButton(onClick = {
                    pairStep = PairStep.SHOW
                    attempt { pairCode = Family.generatePairCode(context) }
                }) { Text(stringResource(R.string.show_a_code)) }
            },
            dismissButton = {
                TextButton(onClick = { pairStep = PairStep.ENTER }) { Text(stringResource(R.string.enter_a_code)) }
            },
        )
    }

    if (pairStep == PairStep.SHOW) {
        AlertDialog(
            onDismissRequest = { if (!busy) { pairStep = null; pairCode = null; problem = null } },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.show_code_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (busy && pairCode == null) Text(stringResource(R.string.working), color = colors.onSurfaceVariant)
                    pairCode?.let {
                        Text(it, style = MaterialTheme.typography.displayMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    Text(
                        stringResource(R.string.show_code_instructions),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { pairStep = null; pairCode = null; problem = null }) { Text(stringResource(R.string.close)) } },
        )
    }

    if (pairStep == PairStep.ENTER) {
        val focusRequester = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { if (!busy) { pairStep = null; enterPairCode = ""; problem = null } },
            containerColor = colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(stringResource(R.string.enter_code_title), style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column {
                    OutlinedTextField(
                        value = enterPairCode,
                        onValueChange = { enterPairCode = Family.cleanCode(it) },
                        label = { Text(stringResource(R.string.pairing_code)) },
                        supportingText = { Text(stringResource(R.string.pairing_code_hint)) },
                        singleLine = true,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (!busy && enterPairCode.length == 6) attempt { Family.redeemPairCode(context, enterPairCode); pairStep = null; enterPairCode = "" }
                        }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                    problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && enterPairCode.length == 6,
                    onClick = { attempt { Family.redeemPairCode(context, enterPairCode); pairStep = null; enterPairCode = "" } },
                ) { Text(stringResource(if (busy) R.string.working else R.string.pair_device)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { pairStep = null; enterPairCode = ""; problem = null }) { Text(stringResource(R.string.cancel)) } },
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

private enum class PairStep { CHOOSE, SHOW, ENTER }

// The family code, large. Tap it to copy, for pasting into a chat; the line under it says so.
@Composable
private fun CopyCode(code: String, hint: String) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var copied by remember(code) { mutableStateOf(false) }
    val copyHint = stringResource(R.string.copy_hint)
    Text(
        code,
        style = MaterialTheme.typography.displayMedium,
        color = if (copied) colors.primary else colors.onSurface,
        modifier = Modifier
            .padding(top = 4.dp)
            .clip(MaterialTheme.shapes.small)
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = copyHint) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Mogar family code", code))
                copied = true
            }
            .semantics { role = Role.Button }
            .padding(horizontal = 12.dp, vertical = 2.dp),
    )
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Text(
        if (copied) stringResource(R.string.copied) else hint,
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight),
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// The box for the phone number: "+63" fixed, ten digits typed, Save with the field empty removes it.
@Composable
private fun NumberDialog(initial: String?, busy: Boolean, problem: String?, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var digits by remember { mutableStateOf(Phone.digits(initial)) }
    val canSave = !busy && digits != Phone.digits(initial) && Phone.complete(digits)
    val focusRequester = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.phone_number), style = MaterialTheme.typography.headlineMedium) },
        text = {
            Column {
                OutlinedTextField(
                    value = digits,
                    onValueChange = { digits = Phone.clean(it) },
                    label = { Text(stringResource(R.string.phone_number)) },
                    prefix = { Text(Phone.PREFIX + " ") },
                    supportingText = { Text(stringResource(if (Phone.complete(digits)) R.string.phone_optional else R.string.phone_ten_digits)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(Phone.store(digits)) }),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = { onSave(Phone.store(digits)) }) {
                Text(stringResource(if (busy) R.string.saving else R.string.save))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

// One box for changing a name: the field, Cancel, Save.
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    busy: Boolean,
    problem: String?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    familyWord: String? = null, // "Family", shown on the side of the field its language puts it
) {
    var value by remember { mutableStateOf(initial) }
    val wordFirst = booleanResource(R.bool.family_word_first)
    val focusRequester = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    fun save() { if (value.isNotBlank() && value.trim() != initial) onSave(value.trim()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title, style = MaterialTheme.typography.headlineMedium) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    // Both family and member names cap at 16 characters when growing.
                    onValueChange = { value = if (familyWord != null) Family.capFamilyName(value, it) else Family.capMemberName(value, it) },
                    label = { Text(title) },
                    singleLine = true,
                    prefix = if (wordFirst) familyWord?.let { { Text("$it ") } } else null,
                    suffix = if (wordFirst) null else familyWord?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (!busy) save() }),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                problem?.let { Text(it, color = colors.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && value.isNotBlank() && value.trim() != initial, onClick = { onSave(value.trim()) }) {
                Text(stringResource(if (busy) R.string.saving else R.string.save))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}
