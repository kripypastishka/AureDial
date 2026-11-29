package dev.auredial.app

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Day = lightColorScheme(
    primary = Color(0xFF254CB8), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDFE7FF), onPrimaryContainer = Color(0xFF193476),
    secondary = Color(0xFF18694F), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7F3E6), onSecondaryContainer = Color(0xFF104C39),
    background = Color(0xFFF4F6FB), onBackground = Color(0xFF172438),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF172438),
    surfaceVariant = Color(0xFFE9EDF5), onSurfaceVariant = Color(0xFF46566C),
    surfaceContainer = Color(0xFFEDF1F8), surfaceContainerLow = Color(0xFFF8FAFE),
    surfaceContainerHigh = Color(0xFFE6EBF4), surfaceContainerHighest = Color(0xFFDDE5F1),
    outline = Color(0xFF748097), outlineVariant = Color(0xFFCCD5E1),
    error = Color(0xFFAF303E), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE2E5), onErrorContainer = Color(0xFF832231),
)

private val Night = darkColorScheme(
    primary = Color(0xFFB3C8FF), onPrimary = Color(0xFF082561),
    primaryContainer = Color(0xFF283F70), onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF8ED8B6), onSecondary = Color(0xFF073A29),
    secondaryContainer = Color(0xFF183E32), onSecondaryContainer = Color(0xFFBAF1D5),
    background = Color(0xFF101722), onBackground = Color(0xFFE6EDFA),
    surface = Color(0xFF192332), onSurface = Color(0xFFE6EDFA),
    surfaceVariant = Color(0xFF263245), onSurfaceVariant = Color(0xFFB1C0D6),
    surfaceContainer = Color(0xFF202C3C), surfaceContainerLow = Color(0xFF161F2D),
    surfaceContainerHigh = Color(0xFF293649), surfaceContainerHighest = Color(0xFF324158),
    outline = Color(0xFF8999B1), outlineVariant = Color(0xFF3D4B60),
    error = Color(0xFFFFB3B7), onError = Color(0xFF640D20),
    errorContainer = Color(0xFF532733), onErrorContainer = Color(0xFFFFDADE),
)

private val DefaultText = Typography()
private val AureTypography = DefaultText.copy(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-1.8).sp),
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-1.1).sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = (-0.45).sp),
    titleLarge = DefaultText.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 26.sp),
    titleMedium = DefaultText.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    labelMedium = DefaultText.labelMedium.copy(letterSpacing = 0.1.sp),
)

internal val AureShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(26.dp),
)

@Composable
internal fun AureTheme(content: @Composable () -> Unit) {
    val palette = if (isSystemInDarkTheme()) Night else Day
    MaterialTheme(colorScheme = palette, typography = AureTypography, shapes = AureShapes, content = content)
}

@Composable
internal fun AureGlyph(@DrawableRes icon: Int, size: Dp = 22.dp, tint: Color = LocalContentColor.current, description: String? = null) {
    Icon(painterResource(icon), description, Modifier.size(size), tint)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pressable(
    enabled: Boolean = true,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.959f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "Control press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.combinedClickable(
        interactionSource = source, indication = LocalIndication.current, enabled = enabled,
        role = role, onLongClick = onLongClick, onClick = onClick,
    )
}

@Composable
internal fun AureIconButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .background(scheme.surfaceContainer)
            .pressable(enabled, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AureGlyph(icon, tint = if (enabled) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.55f), description = label)
    }
}

@Composable
internal fun AureCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(), color = color, shape = AureShapes.large,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun AureAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
    ink: Color = MaterialTheme.colorScheme.onPrimary,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.clip(CircleShape)
            .background(if (enabled) color else scheme.surfaceContainerHigh)
            .pressable(enabled, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
    ) {
        val tint = if (enabled) ink else scheme.onSurfaceVariant
        if (icon != null) AureGlyph(icon, size = 20.dp, tint = tint)
        Text(label, color = tint, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun AureBadge(
    text: String,
    @DrawableRes icon: Int? = null,
    color: Color = MaterialTheme.colorScheme.secondaryContainer,
    ink: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    modifier: Modifier = Modifier,
) {
    val animatedColor by animateColorAsState(color, tween(190), label = "Badge color")
    Row(
        modifier.clip(CircleShape).background(animatedColor).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) AureGlyph(icon, size = 14.dp, tint = ink)
        Text(text, color = ink, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun AureAvatar(
    name: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    @DrawableRes glyph: Int = R.drawable.aure_person,
    color: Color = MaterialTheme.colorScheme.primaryContainer,
    ink: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    photo: ContactPhoto? = null,
    preferFullSize: Boolean = false,
) {
    val initials = remember(name) {
        name.orEmpty().trim().split(' ').filter(String::isNotBlank)
            .take(2).joinToString("") { it.take(1).uppercase() }
    }
    val bitmap = photo?.let { ContactPhotos.rememberBitmap(it, size, preferFullSize) }
    Box(modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(
            bitmap, stringResource(R.string.contact_photo), Modifier.matchParentSize(), contentScale = ContentScale.Crop,
        )
        else if (initials.isBlank()) AureGlyph(glyph, size = size * 0.49f, tint = ink)
        else Text(initials, color = ink, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun AureHeading(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            if (subtitle != null) {
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        trailing?.invoke()
    }
}

@Composable
internal fun AureSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, label ->
            val active = selected == index
            val fill by animateColorAsState(
                if (active) scheme.primaryContainer else scheme.surfaceContainer,
                tween(195), label = "Segment selection",
            )
            Box(
                Modifier.clip(CircleShape).background(fill)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(index) })
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge,
                    color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun AureOption(
    title: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    subtitle: String? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    selected: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(AureShapes.medium).pressable(onClick = onClick)
            .heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            AureGlyph(icon, size = 23.dp, tint = tint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        AureGlyph(if (selected) R.drawable.aure_check else R.drawable.aure_chevron, size = 18.dp,
            tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
    }
}

@Composable
internal fun AureEmpty(
    @DrawableRes icon: Int,
    title: String,
    message: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    AureCard(color = scheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 25.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AureAvatar(null, glyph = icon, size = 51.dp)
            Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            if (message != null) Text(message, textAlign = TextAlign.Center,
                color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            action?.invoke()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AureSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        shape = AureShapes.extraLarge,
    ) {
        Column(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 540.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
    }
}

internal data class SheetChoice(val key: String?, val title: String, @DrawableRes val icon: Int)

@Composable
internal fun AureChoiceSheet(title: String, selection: String?, choices: List<SheetChoice>, onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    AureSheet(onDismiss) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        choices.forEach { choice ->
            AureOption(choice.title, choice.icon, onClick = { onChoose(choice.key); onDismiss() }, selected = choice.key == selection)
        }
    }
}
