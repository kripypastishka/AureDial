package dev.auredial.app

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.Call
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val screening=mutableStateOf(false)
    private val dialer=mutableStateOf(false)
    private val revision=mutableIntStateOf(0)
    private companion object {
        const val PENDING_DIAL = "pending_external_dial_number"
    }
    private class DialRequest(val number: String)
    private var externalDial by mutableStateOf<DialRequest?>(null)
    private var openMissed by mutableStateOf<String?>(null)
    private val roleRequest=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){refresh()}
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        getPreferences(MODE_PRIVATE).edit {
            for (permission in IdentityPermission.entries) {
                result[permission.permission]?.let { granted ->
                    putBoolean(identityDeniedKey(permission), !granted)
                }
            }
        }
        refresh()
    }
    private val setupNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private var callSetup by mutableStateOf(CallSetup.DEFAULT_APP)
    private var lastPresentedCall: String? = null

    private fun refresh() {
        ContactPhotos.invalidate()
        val roles = getSystemService(RoleManager::class.java)
        screening.value = roles?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        dialer.value = isDialer()
        val notifications = getSystemService(NotificationManager::class.java)
        val importance = notifications.getNotificationChannel(INCOMING_CALL_CHANNEL)?.importance
        callSetup = when {
            !dialer.value -> CallSetup.DEFAULT_APP
            !notifications.areNotificationsEnabled() -> CallSetup.NOTIFICATIONS
            importance != null && importance < NotificationManager.IMPORTANCE_HIGH -> CallSetup.CHANNEL
            !canShowCallFullScreen(this) -> CallSetup.FULL_SCREEN
            notifications.getNotificationChannel(MISSED_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE ->
                CallSetup.MISSED
            else -> CallSetup.READY
        }
        revision.intValue++
    }

    private fun openSetting(action: String, configure: Intent.() -> Unit = {}) {
        val destination = Intent(action).apply(configure)
        if (runCatching { startActivity(destination) }.isFailure) {
            openAppDetails()
        }
    }

    private fun identityDeniedKey(permission: IdentityPermission) = "identity_denied_" + permission.permission

    private fun identityAccess(permission: IdentityPermission): IdentityAccess {
        val name = permission.permission
        return when {
            hasPermission(name) -> IdentityAccess.GRANTED
            shouldShowRequestPermissionRationale(name) -> IdentityAccess.REQUEST
            getPreferences(MODE_PRIVATE).getBoolean(identityDeniedKey(permission), false) -> IdentityAccess.SETTINGS
            else -> IdentityAccess.REQUEST
        }
    }

    private fun requestIdentityAccess(permission: IdentityPermission) {
        if (identityAccess(permission) == IdentityAccess.REQUEST) permissions.launch(arrayOf(permission.permission))
        else refresh()
    }

    private fun openAppDetails(): Boolean = runCatching {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }.isSuccess

    private fun configureCalls(step: CallSetup) {
        when (step) {
            CallSetup.DEFAULT_APP -> requestRole(RoleManager.ROLE_DIALER)
            CallSetup.NOTIFICATIONS -> {
                val prefs = getPreferences(MODE_PRIVATE)
                if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS) &&
                    (!prefs.getBoolean("asked_notifications", false) ||
                        shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                ) {
                    prefs.edit { putBoolean("asked_notifications", true) }
                    setupNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else openSetting(Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            }
            CallSetup.CHANNEL, CallSetup.MISSED -> openSetting(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, if (step == CallSetup.MISSED) MISSED_CHANNEL else INCOMING_CALL_CHANNEL)
            }
            CallSetup.FULL_SCREEN -> if (Build.VERSION.SDK_INT >= 34) {
                openSetting(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) {
                    data = ("package:" + packageName).toUri()
                }
            }
            CallSetup.READY -> Unit
        }
    }

    private fun handleIntent(intent:Intent) {
        if (intent.component?.className == MISSED_ACTIVITY) {
            externalDial = null
            openMissed = intent.identifier
        } else if (intent.action == Intent.ACTION_DIAL) {
            openMissed = null
            val number = intent.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart?.take(64).orEmpty()
            externalDial = DialRequest(number)
        }
    }
    private fun requestRole(role:String) {
        val manager=getSystemService(RoleManager::class.java)
        if(manager!=null && manager.isRoleAvailable(role)) runCatching{roleRequest.launch(manager.createRequestRoleIntent(role))}
    }
    private fun place(number:String):Boolean=runCatching {
        if (!isDialer()) {
            val telecom = getSystemService(TelecomManager::class.java)
            val systemDialer = telecom.defaultDialerPackage?.takeIf { it != packageName } ?: telecom.systemDialerPackage
            if (systemDialer == null || systemDialer == packageName) return false
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).setPackage(systemDialer))
        }
        else {
            if(checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {permissions.launch(arrayOf(Manifest.permission.CALL_PHONE));return false}
            getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel",number,null),Bundle())
        }
        true
    }.getOrDefault(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null || !savedInstanceState.containsKey(PENDING_DIAL)) {
            handleIntent(intent)
        } else {
            openMissed = savedInstanceState.getString("pending_missed_event")
            externalDial = savedInstanceState.getString(PENDING_DIAL)?.let(::DialRequest)
        }
        val store = RuleStore(this)
        setContent {
            AureTheme {
                val callUi by CallRuntime.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        CallRuntime.state.collect { state ->
                            val call = state.calls.firstOrNull { isIncomingRinging(it.state) } ?: state.calls.firstOrNull {
                                it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING ||
                                    it.state == Call.STATE_SELECT_PHONE_ACCOUNT
                            }
                            if (call != null && lastPresentedCall != call.id) {
                                lastPresentedCall = call.id
                                startActivity(callScreenIntent(this@MainActivity))
                            } else if (state.calls.isEmpty()) {
                                lastPresentedCall = null
                            }
                        }
                    }
                }
                Home(
                    store = store,
                    defaultPhone = dialer.value,
                    screening = screening.value,
                    revision = revision.intValue,
                    setup = callSetup,
                    inCall = callUi.calls.isNotEmpty(),
                    dialRequest = externalDial,
                )
            }
        }
    }

    @Composable
    private fun Home(
        store: RuleStore, defaultPhone: Boolean, screening: Boolean, revision: Int,
        setup: CallSetup, inCall: Boolean, dialRequest: DialRequest?,
    ) {
        var tab by rememberSaveable { mutableStateOf(HomePage.RECENTS) }
        var subpage by rememberSaveable { mutableStateOf(dialRequest?.let { HomePage.DIAL }) }
        var dialNumber by rememberSaveable { mutableStateOf(dialRequest?.number.orEmpty()) }
        var dialSession by rememberSaveable { mutableIntStateOf(0) }
        var details by remember { mutableStateOf<PhoneRow?>(null) }
        var recordingLink by rememberSaveable { mutableStateOf<RecordingLink?>(null) }
        val page = subpage ?: tab
        val back = { subpage = null; recordingLink = null }
        val stateHolder = rememberSaveableStateHolder()
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        fun notify(id: Int) { scope.launch { snackbar.showSnackbar(getString(id)) } }
        fun openDial(number: String) {
            dialNumber = number
            dialSession++
            subpage = HomePage.DIAL
        }

        LaunchedEffect(openMissed) {
            if (openMissed != null) {
                details = null
                back()
                tab = HomePage.RECENTS
            }
        }
        BackHandler(enabled = subpage != null, onBack = back)
        LaunchedEffect(dialRequest) {
            if (dialRequest != null && externalDial === dialRequest) {
                details = null
                openDial(dialRequest.number)
                externalDial = null
            }
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (subpage == null) HomeDock(tab) {
                    if (it != HomePage.RECENTS) openMissed = null
                    tab = it
                }
            },
            floatingActionButton = {
                if (subpage == null) FloatingActionButton(
                    onClick = { openDial("") }, shape = AureShapes.large,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    AureGlyph(R.drawable.aure_grid, size = 25.dp, description = stringResource(R.string.dial))
                }
            },
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (inCall) {
                    AureAction(
                        stringResource(R.string.open_call), onClick = { startActivity(callScreenIntent(this@MainActivity)) },
                        modifier = Modifier.padding(12.dp).widthIn(max = 530.dp).fillMaxWidth(), icon = R.drawable.aure_answer,
                    )
                }
                AnimatedContent(
                    page, modifier = Modifier.weight(1f).widthIn(max = if (page == HomePage.DIAL) 840.dp else 610.dp).fillMaxWidth(),
                    transitionSpec = {
                        val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        (fadeIn(tween(180, delayMillis = 45)) + slideInHorizontally(tween(245)) { direction * it / 9 })
                            .togetherWith(fadeOut(tween(125)) + slideOutHorizontally(tween(180)) { -direction * it / 12 })
                    },
                    label = "Phone screen",
                ) { destination ->
                    stateHolder.SaveableStateProvider(destination.name) {
                        when (destination) {
                            HomePage.RECENTS, HomePage.CONTACTS -> DirectoryPage(
                                history = destination == HomePage.RECENTS, revision = revision, dialer = defaultPhone,
                                missedEvent = openMissed.takeIf { destination == HomePage.RECENTS && page == destination },
                                onMissedShown = { event ->
                                    if (openMissed == event) {
                                        openMissed = null
                                        acknowledgeVisibleMissedCalls(this@MainActivity, event)
                                    }
                                },
                                setup = setup, onSetup = ::configureCalls,
                                request = {
                                    val permission = if (destination == HomePage.RECENTS) Manifest.permission.READ_CALL_LOG
                                    else Manifest.permission.READ_CONTACTS
                                    permissions.launch(arrayOf(permission))
                                },
                                onDetails = { details = it },
                                onDial = { openDial("") },
                                onCall = { if (!place(it)) notify(R.string.action_failed) },
                            )
                            HomePage.PROTECTION -> ProtectionPage(
                                store, screening, { requestRole(RoleManager.ROLE_CALL_SCREENING) }, ::notify,
                            )
                            HomePage.SETTINGS -> SettingsPage(
                                status = setup, openCalls = { subpage = HomePage.CALLS },
                                openVoice = { subpage = HomePage.VOICE }, openRecording = {
                                    recordingLink = null
                                    subpage = HomePage.RECORDING
                                },
                            )
                            HomePage.CALLS -> {
                                val access = remember(revision) { IdentityPermission.entries.associateWith(::identityAccess) }
                                CallSetupPage(
                                    setup, back, ::configureCalls, access, ::requestIdentityAccess,
                                    openPermissions = { if (!openAppDetails()) notify(R.string.action_failed) },
                                )
                            }
                            HomePage.VOICE -> VoicePage(back, ::notify)
                            HomePage.RECORDING -> RecordingPage(back, recordingLink, inCall, ::notify)
                            HomePage.DIAL -> key(dialSession) {
                                DialPage(dialNumber, defaultPhone, revision, back) { if (place(it)) back() else notify(R.string.action_failed) }
                            }
                        }
                    }
                }
            }
        }
        details?.let { row ->
            NumberDetails(row, revision, store, { details = null }, ::notify, onDial = {
                if (place(row.number)) details = null else notify(R.string.action_failed)
            }, openRecordings = {
                details = null
                recordingLink = it
                subpage = HomePage.RECORDING
            })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // A configuration change can occur before Compose first presents an external number.
        outState.putString("pending_missed_event", openMissed)
        outState.putString(PENDING_DIAL, externalDial?.number)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        FtcSpamStore.refresh(applicationContext)
    }
}

private enum class HomePage(@field:StringRes val title: Int, @field:DrawableRes val icon: Int) {
    RECENTS(R.string.recents, R.drawable.aure_recent),
    CONTACTS(R.string.contacts, R.drawable.aure_contacts),
    PROTECTION(R.string.protect, R.drawable.aure_shield),
    SETTINGS(R.string.settings, R.drawable.aure_settings),
    CALLS(R.string.receive_calls_title, R.drawable.aure_bell),
    VOICE(R.string.voice_title, R.drawable.aure_wave),
    RECORDING(R.string.recording_title, R.drawable.aure_record),
    DIAL(R.string.dial, R.drawable.aure_grid),
}

@Composable
private fun HomeDock(current: HomePage, select: (HomePage) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface, contentColor = scheme.onSurface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = scheme.outlineVariant)
            Row(
                Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                DockTab(HomePage.RECENTS, current, select, Modifier.weight(1f))
                DockTab(HomePage.CONTACTS, current, select, Modifier.weight(1f))
                DockTab(HomePage.PROTECTION, current, select, Modifier.weight(1f))
                DockTab(HomePage.SETTINGS, current, select, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DockTab(page: HomePage, current: HomePage, select: (HomePage) -> Unit, modifier: Modifier) {
    val selected = current == page
    val scheme = MaterialTheme.colorScheme
    val fill by androidx.compose.animation.animateColorAsState(
        if (selected) scheme.primaryContainer else scheme.surface, tween(195), label = "Tab highlight",
    )
    Column(
        modifier.clip(AureShapes.medium).selectable(selected, role = Role.Tab, onClick = { select(page) })
            .heightIn(min = 58.dp).padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(60.dp, 30.dp).clip(androidx.compose.foundation.shape.CircleShape).background(fill), contentAlignment = Alignment.Center) {
            AureGlyph(page.icon, tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant, size = 21.dp)
        }
        Text(stringResource(page.title), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) scheme.onSurface else scheme.onSurfaceVariant)
    }
}
