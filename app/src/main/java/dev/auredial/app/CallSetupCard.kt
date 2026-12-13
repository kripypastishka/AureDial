package dev.auredial.app

import android.Manifest
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class CallSetup(@field:StringRes val description: Int, @field:StringRes val action: Int?) {
    DEFAULT_APP(R.string.default_note, R.string.set_default),
    NOTIFICATIONS(R.string.call_alerts_needed, R.string.notifications),
    MISSED(R.string.missed_channel_needed, R.string.missed_notification_channel),
    CHANNEL(R.string.call_channel_needed, R.string.incoming_call_settings),
    FULL_SCREEN(R.string.call_full_screen_needed, R.string.fullscreen),
    READY(R.string.call_setup_ready, null),
}

@Composable
internal fun PageTop(title: String, back: () -> Unit, closeLabel: String = stringResource(R.string.back)) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AureIconButton(R.drawable.aure_back, closeLabel, back)
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun SettingsPage(status: CallSetup, openCalls: () -> Unit, openVoice: () -> Unit, openRecording: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
    val callTitle = stringResource(R.string.receive_calls_title)
    val recordTitle = stringResource(R.string.recording_title)
    val voiceTitle = stringResource(R.string.voice_title)
    val callsVisible = settingMatches(terms, callTitle, stringResource(R.string.call_search_terms))
    val recordingsVisible = settingMatches(terms, recordTitle, stringResource(R.string.recording_search_terms))
    val voiceVisible = settingMatches(terms, voiceTitle, stringResource(R.string.voice_search_terms))
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        AureHeading(stringResource(R.string.settings), Modifier.padding(vertical = 8.dp))
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.search_settings)) }, leadingIcon = { AureGlyph(R.drawable.aure_search) },
            shape = AureShapes.medium)
        if (callsVisible || recordingsVisible) {
            Text(stringResource(R.string.calls_group), style = MaterialTheme.typography.titleMedium)
            AureCard {
                if (callsVisible) AureOption(
                    callTitle, R.drawable.aure_bell, openCalls,
                    subtitle = stringResource(if (status == CallSetup.READY) R.string.setup_ready_short else R.string.setup_action_needed),
                )
                if (callsVisible && recordingsVisible) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = scheme.outlineVariant)
                if (recordingsVisible) AureOption(recordTitle, R.drawable.aure_record, openRecording,
                    subtitle = stringResource(R.string.recording_library))
            }
        }
        if (voiceVisible) {
            Text(stringResource(R.string.sound_group), style = MaterialTheme.typography.titleMedium)
            AureCard(color = scheme.primaryContainer) {
                AureOption(voiceTitle, R.drawable.aure_wave, openVoice)
            }
        }
        if (!callsVisible && !recordingsVisible && !voiceVisible) {
            AureEmpty(R.drawable.aure_search, stringResource(R.string.search_empty))
        }
    }
}

private fun settingMatches(terms: List<String>, title: String, keywords: String): Boolean =
    terms.all { title.contains(it, ignoreCase = true) || keywords.contains(it, ignoreCase = true) }

@Composable
internal fun CallSetupCard(status: CallSetup, onAction: (CallSetup) -> Unit, showTitle: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val ready = status == CallSetup.READY
    AureCard(color = if (ready) scheme.secondaryContainer else scheme.primaryContainer) {
        val tint = if (ready) scheme.onSecondaryContainer else scheme.onPrimaryContainer
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTitle) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    AureGlyph(if (ready) R.drawable.aure_check else R.drawable.aure_bell, tint = tint)
                    Text(stringResource(R.string.receive_calls_title), style = MaterialTheme.typography.titleMedium, color = tint)
                }
            } else {
                AureBadge(stringResource(if (ready) R.string.setup_ready_short else R.string.setup_action_needed),
                    if (ready) R.drawable.aure_check else R.drawable.aure_info, color = scheme.surface, ink = scheme.onSurface)
            }
            Text(stringResource(status.description), style = MaterialTheme.typography.bodyMedium, color = tint)
            status.action?.let {
                AureAction(stringResource(it), { onAction(status) }, Modifier.fillMaxWidth(), R.drawable.aure_chevron)
            }
        }
    }
}

internal enum class IdentityPermission(
    val permission: String,
    @field:StringRes val label: Int,
    @field:StringRes val explanation: Int,
    @field:StringRes val requestLabel: Int,
    @field:DrawableRes val icon: Int,
) {
    CONTACTS(Manifest.permission.READ_CONTACTS, R.string.contacts,
        R.string.identity_contacts_explanation, R.string.identity_allow_contacts, R.drawable.aure_person),
    SIM(Manifest.permission.READ_PHONE_STATE, R.string.identity_sim,
        R.string.identity_sim_explanation, R.string.identity_allow_sim, R.drawable.aure_sim),
}

internal enum class IdentityAccess(@field:StringRes val label: Int) {
    GRANTED(R.string.identity_granted),
    REQUEST(R.string.identity_missing),
    SETTINGS(R.string.identity_change_in_settings),
}

@Composable
internal fun CallSetupPage(
    status: CallSetup,
    back: () -> Unit,
    configure: (CallSetup) -> Unit,
    access: Map<IdentityPermission, IdentityAccess>,
    requestIdentity: (IdentityPermission) -> Unit,
    openPermissions: () -> Unit,
) {
    var showIdentity by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageTop(stringResource(R.string.receive_calls_title), back)
        CallSetupCard(status, configure, showTitle = false)
        AureCard {
            AureOption(stringResource(R.string.identity_title), R.drawable.aure_sim, { showIdentity = true },
                subtitle = stringResource(R.string.identity_hint))
        }
    }
    if (showIdentity) {
        IdentitySheet(access, requestIdentity, openPermissions, onClose = { showIdentity = false })
    }
}

@Composable
private fun IdentitySheet(
    access: Map<IdentityPermission, IdentityAccess>,
    request: (IdentityPermission) -> Unit,
    openPermissions: () -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AureSheet(onClose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.identity_access_title), style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f))
            AureIconButton(R.drawable.aure_close, stringResource(R.string.close_details), onClose)
        }
        IdentityPermission.entries.forEach { permission ->
            val state = access.getValue(permission)
            AureCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AureGlyph(permission.icon, tint = scheme.primary)
                        Text(stringResource(permission.label), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(stringResource(state.label), style = MaterialTheme.typography.labelLarge,
                        color = if (state == IdentityAccess.GRANTED) scheme.secondary else scheme.onSurface)
                    Text(stringResource(permission.explanation), style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant)
                    if (state == IdentityAccess.REQUEST) {
                        AureAction(stringResource(permission.requestLabel), { request(permission) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        AureAction(stringResource(R.string.identity_android_settings), openPermissions,
            Modifier.fillMaxWidth(), R.drawable.aure_settings, color = scheme.surfaceContainer, ink = scheme.onSurface)
    }
}

@Composable
internal fun SettingsSwitch(
    @StringRes label: Int, checked: Boolean, enabled: Boolean = true, subtitle: String? = null,
    onChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(AureShapes.medium)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch, enabled = enabled)
            .heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall,
                color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled,
            thumbContent = if (checked) ({ AureGlyph(R.drawable.aure_check, size = 14.dp) }) else null)
    }
}
