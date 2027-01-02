package io.github.patschgoo.anibox.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.home.HomeEngine
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.SetupState
import io.github.patschgoo.anibox.SetupStep
import io.github.patschgoo.anibox.sync.QrCode
import io.github.patschgoo.anibox.net.NearbyDevice

/** What the setup screen can do (MainViewModel in the app, nothing in the screenshots). */
interface SetupActions {
    fun step(step: SetupStep)
    fun back()
    fun qrText(text: String): String?
    fun typed(host: String, share: String, folder: String): String?
    fun connect(user: String, password: String, address: String)
    /** "Use this device's own drives" (the Shield): no password. */
    fun useLocal() {}
    /** "Start without a PC": this device makes its own sync folder and keeps the library. */
    fun startWithoutPc() {}
    /**
     * "Found on your Wi-Fi" (0.33.0): the 6-digit code from another screen. 0.44.0: a code that fits always links the
     * two devices; [withLibrary] also uses that device's library when it has one. [done] gets what happened.
     */
    fun useCode(code: String, onlyId: String?, withLibrary: Boolean, done: (CodeResult) -> Unit) { done(CodeResult()) }
    /** 0.46.0: one tap on a device that can be asked ("Link with this phone?" there). */
    fun ask(d: io.github.patschgoo.anibox.net.NearbyDevice) {}
    /** "Pick the folder" on this device's drives ("" = the drives). */
    suspend fun listLocal(path: String): FolderListing = FolderListing(emptyList(), false, root = true)
    fun pickLocal(path: String) {}
    /** "Pick the folder" on the share the phone signed in to. */
    suspend fun listShare(path: String): FolderListing = FolderListing(emptyList(), false)
    fun pickShare(path: String, hasSyncChild: Boolean) {}
    /** 0.52.0: "Continue": the setup is done (the Sync folder was made by itself). */
    fun finish() {}
    /** 0.52.0: Scan now, after libraries were ticked and saved. */
    fun scanNow() {}
}

@Composable
fun SetupScreen(
    state: SetupState,
    actions: SetupActions,
    nearby: List<NearbyDevice> = emptyList(),
    /** 0.44.0: this device's own code for the others (Link a phone or PC), so a device without a library can be linked. */
    linkCard: @Composable () -> Unit = {},
    linked: Set<String> = emptySet(),
    /** 0.44.2 (user: "check for updates on android even without anything setup"): this version and Look for an update. */
    update: @Composable () -> Unit = {},
    /** 0.52.0: the libraries picker (nothing ticked); calls back with true when it saved. */
    libraries: @Composable (onDone: (Boolean) -> Unit) -> Unit = {},
    /** 0.52.0: how many libraries are ticked now (Scan now shows when there are any). */
    picked: Int = 0,
    scanner: @Composable (Modifier, (String) -> Boolean) -> Unit = { m, f -> QrScanner(m, f) },
) {
    // On a TV the choices would stretch across the whole screen: half the width, in the middle.
    val wide = LocalTv.current
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(AniColors.bg), contentAlignment = Alignment.TopCenter) {
    Column(
        (if (wide) Modifier.fillMaxHeight().widthIn(max = 520.dp) else Modifier.fillMaxSize())
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.step != SetupStep.CHOOSE || state.fromSettings) {
                IconButton(modifier = Modifier.focusRing(24.dp), onClick = { if (!state.busy) actions.back() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                }
                HGap(4)
            }
            Logo()
            HGap(10)
            Text(stringResource(R.string.brand), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
        }
        Gap(20)
        SetupDebug(state.error != null)
        when (state.step) {
            SetupStep.CHOOSE -> Choose(state, actions, nearby, linkCard, linked, libraries, picked)
            SetupStep.PICK_LOCAL -> FolderBrowser(
                stringResource(R.string.pair_pick_title), stringResource(R.string.pair_pick_local_note),
                actions::listLocal, { p, _ -> actions.pickLocal(p) }, stringResource(R.string.pair_make_here), state.busy, state.error,
            )
            SetupStep.BROWSE -> FolderBrowser(
                stringResource(R.string.pair_pick_title), stringResource(R.string.pair_pick_share_note, state.target?.share ?: ""),
                actions::listShare, { p, l -> actions.pickShare(p, l.items.any { it.sync }) }, stringResource(R.string.pair_use_folder), state.busy, state.error,
            )
            SetupStep.SCAN -> Scan(state, actions, scanner)
            SetupStep.PASTE -> Paste(state, actions)
            SetupStep.TYPE -> Typed(state, actions)
            SetupStep.SIGN_IN -> SignInStep(state, actions)
        }
        if (state.step == SetupStep.CHOOSE) {
            Gap(20)
            Text(stringResource(R.string.setup_version, io.github.patschgoo.anibox.BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            update()
        }
    }
    }
}

/**
 * 0.36.2: "Send debug info" right in the setup, after a step failed or when the app closed by itself last time
 * (the user's Shield and phone did, and Settings can't be reached before the setup is done).
 */
@Composable
private fun SetupDebug(failed: Boolean) {
    val context = LocalContext.current
    var crashed by remember { mutableStateOf(io.github.patschgoo.anibox.debug.CrashMarker.present()) }
    var note by remember { mutableStateOf<String?>(null) }
    var openReport by remember { mutableStateOf(false) }
    if (openReport) CrashAlert(onClose = { openReport = false; crashed = io.github.patschgoo.anibox.debug.CrashMarker.present() })
    val notSent = stringResource(R.string.setup_debug_not_sent)
    val copied = stringResource(R.string.debug_copied)
    val notCopied = stringResource(R.string.debug_not_copied)
    if (!crashed && !failed && note == null) return
    if (crashed) {
        Text(stringResource(R.string.setup_crashed), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
        Gap(8)
    }
    ButtonRow { // 0.70.0, screen review item 2: wraps, so "Open report" never breaks letter by letter
        PrimaryButton(stringResource(R.string.debug_send)) {
            note = try {
                io.github.patschgoo.anibox.debug.DebugReport.send(context, if (crashed) "from the setup, after a crash" else "from the setup")
                io.github.patschgoo.anibox.debug.CrashMarker.clear()
                crashed = false
                null
            } catch (e: Exception) {
                String.format(notSent, e.javaClass.simpleName)
            }
        }
        androidx.compose.material3.OutlinedButton(onClick = {
            note = try {
                io.github.patschgoo.anibox.debug.DebugReport.copy(context, "from the setup")
                copied
            } catch (e: Exception) {
                String.format(notCopied, e.javaClass.simpleName)
            }
        }, modifier = Modifier.focusRing(20.dp)) { Text(stringResource(R.string.debug_copy)) }
        if (crashed) {
            QuietButton(stringResource(R.string.crash_open)) { openReport = true } // 0.61.2
            androidx.compose.material3.TextButton(onClick = { io.github.patschgoo.anibox.debug.CrashMarker.clear(); crashed = false }, modifier = Modifier.focusRing(20.dp)) {
                Text(stringResource(R.string.setup_crashed_dismiss), color = AniColors.soft)
            }
        }
    }
    DebugOnPhone(if (crashed) "from the setup, after a crash, for a phone" else "from the setup, for a phone") // 0.60.1: TVs
    note?.let { Gap(6); Text(it, style = MaterialTheme.typography.bodySmall, color = AniColors.muted) }
    Gap(16)
}

@Composable
private fun Choose(
    state: SetupState, actions: SetupActions, nearby: List<NearbyDevice>, linkCard: @Composable () -> Unit = {}, linked: Set<String> = emptySet(),
    libraries: @Composable (onDone: (Boolean) -> Unit) -> Unit = {}, picked: Int = 0,
) {
    Kicker(stringResource(R.string.setup_kicker))
    Gap(6)
    Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
    Gap(10)
    Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge, color = AniColors.soft)
    Gap(24)
    // A TV has no camera: typing the share comes first there (the PC's "Copy as text" also works).
    val context = LocalContext.current
    val camera = hasCamera(context)
    val tv = LocalTv.current
    var asked by rememberSaveable { mutableStateOf(false) }
    var noPage by rememberSaveable { mutableStateOf(false) }
    var afterAccess by rememberSaveable { mutableStateOf(0) } // 0 = tick libraries on the drives
    // 0.52.0 (point 5): "Use this device's own drives" opens the list of the drives' folders, nothing ticked
    var libsOpen by rememberSaveable { mutableStateOf(false) }
    var libsSaved by rememberSaveable { mutableStateOf(false) }
    fun afterRead() { libsOpen = true }
    // 0.60.1 (user: "why back to the beginning screen?"): coming back from Android's "All files access" page, carry on
    // with the drives' folders instead of showing the first screen as if nothing had happened
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && asked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Environment.isExternalStorageManager()
            ) {
                asked = false
                if (afterAccess == 0) libsOpen = true
            }
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }
    val readAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) afterRead() }
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf(false) }
    // Reading the drives needs "All files access" once; then [afterAccess] runs.
    fun withAccess(what: Int) {
        if (state.busy || looking) return
        afterAccess = what
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fun ask() {
                asked = true
                noPage = !openFileAccess(context)
            }
            when {
                Environment.isExternalStorageManager() -> afterRead()
                what == 0 -> {
                    // some Shield versions let the app read the drives without the permission; looking walks the
                    // drives, so off the main thread (review 2026-12-02)
                    looking = true
                    scope.launch {
                        val found = try {
                            // 0.60.1: a listed folder isn't enough (Android lists folders but hides their files without
                            // the access, so the Shield scan found 0 shows): a video file must be visible
                            withContext(Dispatchers.IO) { HomeEngine.anyVideo(LocalDrives.volumes().filter { it.canRead() }) }
                        } finally {
                            looking = false
                        }
                        if (found) afterRead() else ask()
                    }
                }
                else -> ask()
            }
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            afterRead()
        } else {
            readAsk.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    // 0.60.1 (user: "why can I just click Continue?"): with nothing set up yet it is "Skip for now", said plainly:
    // nothing breaks, the library stays empty until libraries are ticked in Settings → Library or a device is linked
    val ready = picked > 0 || libsSaved || linked.isNotEmpty()
    if (ready) {
        PrimaryButton(stringResource(R.string.setup_continue), if (state.localDrives) Modifier else Modifier.firstFocus(tv)) { actions.finish() }
    } else {
        QuietButton(stringResource(R.string.setup_skip), if (state.localDrives) Modifier else Modifier.firstFocus(tv)) { actions.finish() }
        Gap(4)
        Text(stringResource(R.string.setup_skip_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
    Gap(16)
    if (state.localDrives) {
        // The Shield itself: the drives are plugged in here, so the app reads them directly (A2/A3). 0.52.0: you tick
        // the libraries yourself; nothing is read until Scan now.
        ChoiceCard(Icons.Filled.Storage, stringResource(R.string.setup_local), stringResource(R.string.setup_libs_hint), primary = true,
            modifier = Modifier.firstFocus(tv)) { withAccess(0) }
        if (libsSaved || picked > 0) {
            Gap(8)
            if (libsSaved) Text(stringResource(R.string.home_saved), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
            if (picked > 0) { Gap(6); QuietButton(stringResource(R.string.home_scan)) { actions.scanNow() } }
        }
        if (libsOpen) libraries { saved -> libsOpen = false; if (saved) libsSaved = true }
        if (asked) {
            Gap(6)
            Text(stringResource(if (noPage) R.string.setup_local_no_page else R.string.setup_local_access), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (state.busy || looking) {
            Gap(8)
            CircularProgressIndicator(Modifier.size(22.dp), color = AniColors.acc, strokeWidth = 2.dp)
        }
        state.error?.let { Gap(8); ErrorBox(it) }
        Gap(12)
    }
    // 0.60.0 (review D4): next to adding folders, "Already have AniBox on another device? Link it" opens Devices and link
    if (!state.fromSettings) {
        val foldContext = androidx.compose.ui.platform.LocalContext.current
        WelcomeLinkButton {
            Folds.set(foldContext, "devices.link", true) // 0.90.0: it opened on a closed "Link a device" row
            SettingsNav.open(SettingsGroup.DEVICES)
            SettingsNav.openSettingsTab = true
            actions.finish()
        }
        Gap(16)
    }
    // Other AniBox devices on this Wi-Fi that know the library (the PC, the Shield, a phone), and the code field.
    NearbyChoices(nearby, actions::useCode, firstFocus = false, linked = linked, onAsk = actions::ask)
    linkCard()
    Gap(16)
    // 0.52.0: a shared Sync folder only for a PC or Shield that still runs an older AniBox
    Text(stringResource(R.string.setup_shared_title), style = MaterialTheme.typography.titleMedium, color = AniColors.text)
    Text(stringResource(R.string.setup_shared_hint), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    Gap(8)
    if (camera) {
        ChoiceCard(Icons.Filled.QrCodeScanner, stringResource(R.string.setup_scan), stringResource(R.string.setup_scan_hint)) {
            actions.step(SetupStep.SCAN)
        }
        Gap(12)
    }
    if (!camera) {
        ChoiceCard(Icons.Filled.Edit, stringResource(R.string.setup_type), stringResource(R.string.setup_type_hint)) {
            actions.step(SetupStep.TYPE)
        }
        Gap(12)
    }
    ChoiceCard(Icons.Filled.ContentPaste, stringResource(R.string.setup_paste), stringResource(R.string.setup_paste_hint)) {
        actions.step(SetupStep.PASTE)
    }
    if (camera) {
        Gap(12)
        ChoiceCard(Icons.Filled.Edit, stringResource(R.string.setup_type), stringResource(R.string.setup_type_hint)) {
            actions.step(SetupStep.TYPE)
        }
    }
    Gap(24)
    Text(stringResource(R.string.setup_privacy), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
}

/**
 * Android's "All files access" page for this app (needed to read the Shield's own drives). Android TV may not
 * have it (R11): then the app's own settings page, and false so the screen explains the way in.
 */
internal fun openFileAccess(context: Context): Boolean {
    val pkg = Uri.parse("package:" + context.packageName)
    for (i in listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    )) {
        try {
            context.startActivity(i)
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) } catch (_: Exception) { }
    return false
}

@Composable
private fun ChoiceCard(icon: ImageVector, title: String, hint: String, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .focusRing(14.dp, grow = 1.02f)
            .clip(shape)
            .background(AniColors.s1)
            .border(1.dp, if (primary) AniColors.acc.copy(alpha = 0.6f) else AniColors.line2, shape)
            .clickableRow(onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = AniColors.acc, modifier = Modifier.size(28.dp))
        HGap(14)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = AniColors.text)
            Gap(2)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
}

@Composable
private fun Scan(state: SetupState, actions: SetupActions, scanner: @Composable (Modifier, (String) -> Boolean) -> Unit) {
    val context = LocalContext.current
    var granted by rememberSaveable {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        refused = !ok
    }
    Text(stringResource(R.string.setup_scan), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
    Gap(8)
    Text(stringResource(R.string.setup_scan_where), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
    Gap(16)
    if (granted) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(2.dp, AniColors.acc.copy(alpha = 0.5f), RoundedCornerShape(18.dp)),
        ) {
            scanner(Modifier.fillMaxSize()) { text -> actions.qrText(text) == null }
        }
    } else {
        Text(
            stringResource(if (refused) R.string.setup_camera_refused else R.string.setup_camera_why),
            style = MaterialTheme.typography.bodyMedium,
            color = AniColors.muted,
        )
        Gap(12)
        PrimaryButton(stringResource(R.string.setup_camera_allow)) { ask.launch(Manifest.permission.CAMERA) }
    }
    state.error?.let { ErrorBox(it) }
    Gap(16)
    TextButton(modifier = Modifier.focusRing(20.dp), onClick = { actions.step(SetupStep.PASTE) }) { Text(stringResource(R.string.setup_paste_instead)) }
}

@Composable
private fun Paste(state: SetupState, actions: SetupActions) {
    var text by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.setup_paste), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
    Gap(8)
    Text(stringResource(R.string.setup_paste_where), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
    Gap(16)
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        placeholder = { Text("{\"v\":1,\"type\":\"anibox-sync\",…}") },
        colors = fieldColors(),
    )
    state.error?.let { ErrorBox(it) }
    Gap(16)
    PrimaryButton(stringResource(R.string.common_next), enabled = text.isNotBlank()) { actions.qrText(text) }
}

@Composable
private fun Typed(state: SetupState, actions: SetupActions) {
    val old = state.target?.takeUnless { it.isHere } // 0.52.0: the own Sync folder is no share to type
    var host by rememberSaveable { mutableStateOf(old?.host ?: "") }
    var share by rememberSaveable { mutableStateOf(old?.share ?: "") }
    var folder by rememberSaveable { mutableStateOf(old?.path ?: "") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    Text(stringResource(R.string.setup_type), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
    Gap(8)
    Text(stringResource(R.string.setup_type_where), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
    Gap(16)
    Field(host, { host = it }, stringResource(R.string.setup_host), stringResource(R.string.setup_host_hint))
    Gap(10)
    Field(share, { share = it }, stringResource(R.string.setup_share), stringResource(R.string.setup_share_hint))
    Gap(10)
    Field(folder, { folder = it }, stringResource(R.string.setup_folder), stringResource(R.string.setup_folder_hint), last = true)
    (error ?: state.error)?.let { ErrorBox(it) }
    Gap(16)
    PrimaryButton(stringResource(R.string.common_next)) { error = actions.typed(host, share, folder) }
}

@Composable
private fun SignInStep(state: SetupState, actions: SetupActions) {
    val t = state.target ?: return
    var user by rememberSaveable(t.host) { mutableStateOf(state.user) }
    var password by rememberSaveable(t.host) { mutableStateOf("") }
    var address by rememberSaveable(t.host) { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(false) }
    Kicker(stringResource(R.string.setup_signin_kicker))
    Gap(6)
    Text(stringResource(R.string.setup_signin_title), style = MaterialTheme.typography.headlineSmall, color = AniColors.text)
    Gap(12)
    InfoBox {
        Text(t.display, style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        if (t.pc.isNotEmpty()) {
            Gap(2)
            Text(stringResource(R.string.setup_from_pc, t.pc), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
        if (state.foundOn.isNotEmpty()) {
            Gap(6)
            Text(stringResource(R.string.setup_found_on, state.foundOn), style = MaterialTheme.typography.bodySmall, color = AniColors.soft)
        }
    }
    Gap(12)
    Text(stringResource(R.string.setup_signin_where), style = MaterialTheme.typography.bodyMedium, color = AniColors.soft)
    Gap(16)
    Field(user, { user = it }, stringResource(R.string.setup_user), "", enabled = !state.busy)
    Gap(10)
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text(stringResource(R.string.setup_password)) },
        singleLine = true,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (state.askAddress) ImeAction.Next else ImeAction.Done),
        trailingIcon = {
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = { show = !show }) {
                Icon(
                    if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (show) R.string.setup_password_hide else R.string.setup_password_show),
                )
            }
        },
        colors = fieldColors(),
    )
    if (state.askAddress) {
        Gap(10)
        // A name: its address. An address already: the device's other one (home or Tailscale).
        val other = QrCode.isIpv4(t.host)
        Field(
            address, { address = it },
            stringResource(if (other) R.string.setup_address_other else R.string.setup_address, t.host),
            stringResource(if (other) R.string.setup_address_other_hint else R.string.setup_address_hint),
            last = true, enabled = !state.busy, number = true,
        )
    }
    state.error?.let { ErrorBox(it) }
    if (state.canBrowse && !state.busy) {
        // The password worked, only the folder is wrong: pick it instead of typing it again.
        Gap(10)
        QuietButton(stringResource(R.string.pair_pick_title)) { actions.step(SetupStep.BROWSE) }
    }
    Gap(16)
    Row(verticalAlignment = Alignment.CenterVertically) {
        PrimaryButton(stringResource(R.string.setup_connect), enabled = !state.busy) { actions.connect(user, password, address) }
        if (state.busy) {
            HGap(14)
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = AniColors.acc)
            HGap(10)
            Text(stringResource(R.string.setup_testing), color = AniColors.muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Gap(20)
    Text(stringResource(R.string.setup_password_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    last: Boolean = false,
    enabled: Boolean = true,
    number: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (placeholder.isEmpty()) null else ({ Text(placeholder, color = AniColors.muted) }),
        singleLine = true,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
            autoCorrectEnabled = false,
        ),
        colors = fieldColors(),
    )
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AniColors.acc,
    unfocusedBorderColor = AniColors.line2,
    focusedContainerColor = AniColors.s1,
    unfocusedContainerColor = AniColors.s1,
    disabledContainerColor = AniColors.s1,
    cursorColor = AniColors.acc,
    focusedLabelColor = AniColors.acc,
)

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    // 0.79.0: on a TV a button that turns off while busy (Scan now …) keeps the remote's focus; it only looks off
    val tv = LocalTv.current
    Button(
        onClick = { if (enabled) onClick() },
        enabled = enabled || tv,
        modifier = modifier.focusRing().heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = if (enabled) ButtonDefaults.buttonColors(containerColor = AniColors.acc, contentColor = AniColors.on)
        else ButtonDefaults.buttonColors(containerColor = AniColors.s2, contentColor = AniColors.muted, disabledContainerColor = AniColors.s2, disabledContentColor = AniColors.muted),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val tv = LocalTv.current
    OutlinedButton(
        onClick = { if (enabled) onClick() },
        enabled = enabled || tv,
        modifier = modifier.focusRing().heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (enabled) AniColors.line2 else AniColors.line),
        colors = if (enabled) ButtonDefaults.outlinedButtonColors(containerColor = AniColors.s1, contentColor = AniColors.text)
        else ButtonDefaults.outlinedButtonColors(containerColor = AniColors.s1, contentColor = AniColors.muted),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun ErrorBox(text: String) {
    Gap(12)
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AniColors.red.copy(alpha = 0.08f))
            .border(1.dp, AniColors.red.copy(alpha = 0.35f), shape)
            .padding(12.dp),
    ) { Text(text, color = AniColors.text, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
fun InfoBox(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AniColors.s1)
            .border(1.dp, AniColors.line, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) { content() }
}

fun Modifier.clickableRow(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)
