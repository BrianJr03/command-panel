package jr.brian.commandpannel.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import jr.brian.commandpannel.ui.components.GamepadButton
import jr.brian.commandpannel.ui.components.GamepadGlyph
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.tccCard
import jr.brian.commandpannel.ui.components.tccLookBackdrop
import jr.brian.commandpannel.ui.theme.LocalTccColors
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.TccUiLook
import jr.brian.commandpannel.ui.theme.lookLabel
import jr.brian.commandpannel.ui.theme.tccDisplayTextStyle
import jr.brian.commandpannel.ui.theme.tccLookColors
import jr.brian.commandpannel.ui.theme.tccTextStyle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.ui.zIndex
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.components.painter
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import java.text.Collator
import kotlin.math.abs
import jr.brian.commandpannel.ui.components.SquircleShape
import kotlin.math.min
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Gamepad-focusable building blocks shared by the companion screens (settings sections, Themes, the theme editor).
 * All of them route through the companion theming hooks, so they restyle with the active look.
 */

// ---- gamepad focus plumbing ----

@Composable
internal fun focusState(): MutableState<Boolean> = remember { mutableStateOf(false) }

/** Makes a node focusable, reports focus into [focused], and fires [onActivate] on A / center / enter. */
internal fun Modifier.focusControl(focused: MutableState<Boolean>, onActivate: () -> Unit): Modifier = composed {
    // Reports this control's on-screen bounds to [LocalFocusedBounds] when it gains focus (pane D-pad handling).
    val tracker = LocalFocusedBounds.current
    val inPane = LocalInContentPane.current
    val bounds = remember { arrayOfNulls<Rect>(1) }
    val requester = remember { FocusRequester() }
    onGloballyPositioned { bounds[0] = it.boundsInRoot() }
        .focusRequester(requester)
        .onFocusChanged {
            focused.value = it.isFocused
            if (it.isFocused) {
                tracker?.rect = bounds[0]
                // Remembered so D-pad Right from the rail can return here.
                if (inPane) tracker?.lastInPane = requester
            }
        }
        .onKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown &&
                (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.ButtonA)
            ) { onActivate(); true } else false
        }
        .focusable()
}

/** Bounds of the most recently focused companion control, so a pane can tell where a D-pad move landed. */
internal class FocusedBounds {
    var rect: Rect? = null
    /** The control that last had focus inside the content pane (cleared when the section changes). */
    var lastInPane: FocusRequester? = null

    /** Moves focus back to [lastInPane]; false when there's none or it has left the composition. */
    fun returnToPane(): Boolean {
        val r = lastInPane ?: return false
        return runCatching { r.requestFocus() }.isSuccess
    }
}

/** True for content inside the settings pane, so its controls (not the rail's) are remembered for D-pad Right. */
internal val LocalInContentPane = staticCompositionLocalOf { false }

internal val LocalFocusedBounds = staticCompositionLocalOf<FocusedBounds?> { null }

// ---- theming hooks ----
// With "Companion follows overlay look" off, CompanionTheme provides the stock spec and the default palette, so
// every hook below resolves to the companion's original style.

/** The active companion colors. */
internal val p: CompanionPalette
    @Composable get() = LocalCompanionPalette.current

/** Corner shape for rows, buttons and chips: the look's control shape when themed, else [default] radius. */
@Composable
internal fun controlShape(default: Dp): Shape =
    if (LocalCompanionThemed.current) LocalTccLookSpec.current.slider.controlShape else RoundedCornerShape(default)

/**
 * The active look's card shape for companion cards. Looks size their card shapes for the overlay's small cards, and a
 * percentage radius (stock's `RoundedCornerShape(16)`, pill) or a squircle grows with the card, so on a tall companion
 * card the corners would clip its first and last rows. Corners are resolved as if the card's shorter side were at
 * most [CARD_CORNER_REFERENCE], so every look keeps overlay-sized corners; fixed-dp and chamfer corners are unchanged.
 */
@Composable
internal fun cardShape(): Shape {
    if (!LocalCompanionThemed.current) return RoundedCornerShape(18.dp)
    val shape = LocalTccLookSpec.current.panelCardShape
    return remember(shape) {
        when (shape) {
            is CornerBasedShape -> CappedCornerShape(shape, CARD_CORNER_REFERENCE)
            is SquircleShape -> shape.capped(CARD_CORNER_REFERENCE)
            else -> shape
        }
    }
}

/** Short side, roughly an overlay card's, that companion card corners are resolved against. */
private val CARD_CORNER_REFERENCE = 120.dp

/** [base] with each corner resolved as if the shape were at most [reference] on each side (see [cardShape]). */
private class CappedCornerShape(private val base: CornerBasedShape, private val reference: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val refPx = with(density) { reference.toPx() }
        val ref = Size(min(size.width, refPx), min(size.height, refPx))
        fun fixed(corner: CornerSize) = CornerSize(corner.toPx(ref, density))
        return base.copy(fixed(base.topStart), fixed(base.topEnd), fixed(base.bottomEnd), fixed(base.bottomStart))
            .createOutline(size, layoutDirection, density)
    }
}

/** Scale-on-focus animation; snaps for looks that opt out of motion (E-Ink). */
@Composable
internal fun focusScale(focused: Boolean, to: Float, label: String): State<Float> =
    if (LocalTccLookSpec.current.traits.animate) animateFloatAsState(if (focused) to else 1f, label = label)
    else animateFloatAsState(if (focused) to else 1f, snap(), label = label)

@Composable
internal fun focusColor(target: Color, label: String): State<Color> =
    if (LocalTccLookSpec.current.traits.animate) animateColorAsState(target, label = label)
    else animateColorAsState(target, snap(), label = label)

/**
 * Card surface: the companion's bordered panel, or the active look's card renderer (glass, brutalist shadow, HUD
 * chamfer, neon tube, …) when themed. The accent focus ring is kept on every look so gamepad focus stays obvious.
 */
@Composable
internal fun Modifier.companionCard(focused: Boolean = false, focusable: Boolean = false): Modifier {
    val shape = cardShape()
    if (!LocalCompanionThemed.current) {
        val bg by focusColor(if (focused) p.surfaceHigh else p.surface, "cardBg")
        return clip(shape).background(bg)
            .border(if (focused) 2.dp else 1.dp, if (focused) p.accent else p.border, shape)
    }
    val card = tccCard(LocalTccLookSpec.current, LocalTccColors.current, tccLookColors(), focused = focused && focusable, shape = shape)
    return if (focused) card.border(2.dp, p.accent, shape) else card
}

// ---- shared building blocks ----

/** A plain visual container (not a focus target); its rows are the focus targets. */
@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().companionCard().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
internal fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(3.dp, 13.dp).clip(CircleShape).background(p.accent))
        Spacer(Modifier.width(8.dp))
        Text(lookLabel(text).uppercase(), color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, style = tccTextStyle())
    }
}

@Composable
internal fun CardTitle(text: String) =
    Text(lookLabel(text), color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle())

@Composable
internal fun CardDesc(text: String) = Text(text, color = p.textSecondary, fontSize = 13.sp)

@Composable
internal fun InfoLine(text: String, tone: Color = p.textSecondary) = Text(text, color = tone, fontSize = 12.sp)

/** A focusable surface that brightens + scales when focused and fires [onActivate] on A/center. */
@Composable
internal fun FocusCard(onActivate: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val f = focusState()
    val scale by focusScale(f.value, 1.015f, "cardScale")
    Column(
        modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .focusControl(f, onActivate)
            .companionCard(focused = f.value, focusable = true)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
internal fun SwitchCard(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    FocusCard(onActivate = { onChange(!checked) }, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CardTitle(title)
                CardDesc(description)
            }
            Spacer(Modifier.width(16.dp))
            AccentSwitch(checked, onChange)
        }
    }
}

@Composable
internal fun AccentSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = Switch(
    checked = checked,
    onCheckedChange = onChange,
    colors = SwitchDefaults.colors(
        checkedTrackColor = p.accent,
        checkedThumbColor = p.onAccent,
        uncheckedTrackColor = p.surfaceHigh,
        uncheckedBorderColor = p.border,
        uncheckedThumbColor = p.textTertiary,
    ),
)

/** A focusable selectable row (brightens + scales when focused). [onLongClick] adds a touch long press. */
@Composable
internal fun FocusRow(
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val f = focusState()
    val shape = controlShape(12.dp)
    val scale by focusScale(f.value, 1.015f, "rowScale")
    val bg by focusColor(
        when { f.value -> p.surfaceHigh; selected -> p.accentSoft; else -> Color.Transparent },
        "rowBg",
    )
    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(bg)
            .then(if (f.value) Modifier.border(1.5.dp, p.accent, shape) else Modifier)
            .focusControl(f, onClick)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onLongClick = onLongClick,
                        onClick = onClick,
                    )
                } else {
                    Modifier.noRippleClickable(onClick = onClick)
                },
            )
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** A focusable switch row inside a card (several toggles sharing one card); A or a tap flips it. */
@Composable
internal fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    FocusRow(selected = false, onClick = { onChange(!checked) }) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
            CardDesc(description)
        }
        Spacer(Modifier.width(16.dp))
        AccentSwitch(checked, onChange)
    }
}

@Composable
internal fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    FocusRow(selected, onClick) {
        Text(
            label, color = if (selected) p.textPrimary else p.textSecondary, fontSize = 15.sp,
            style = tccTextStyle(), modifier = Modifier.weight(1f),
        )
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = p.accent, unselectedColor = p.textTertiary),
        )
    }
}

/** A focusable action button. */
@Composable
internal fun AccentButton(
    text: String,
    enabled: Boolean = true,
    glyph: GamepadButton? = null,
    onClick: () -> Unit,
) {
    val f = focusState()
    val shape = controlShape(12.dp)
    val scale by focusScale(f.value, 1.05f, "btnScale")
    val bg = when { !enabled -> p.surfaceHigh; f.value -> p.accentFocused; else -> p.accent }
    Box(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(bg)
            .then(if (f.value) Modifier.border(1.5.dp, p.onAccent, shape) else Modifier)
            .then(if (enabled) Modifier.focusControl(f, onClick).noRippleClickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        val fg = if (enabled) p.onAccent else p.textTertiary
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            glyph?.let { GamepadGlyph(it, fg, tccTextStyle()) }
            Text(lookLabel(text), color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle())
        }
    }
}

/** A focusable compact pill (replay window, reorder arrows). */
@Composable
internal fun Chip(
    text: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    glyph: GamepadButton? = null,
    /**
     * Stays focusable (doing nothing) while disabled. For buttons that disable themselves while focused, like a
     * stepper's + at its maximum: a node that stops being focusable drops focus to the screen's first control.
     */
    focusableWhenDisabled: Boolean = false,
    onClick: () -> Unit,
) {
    val f = focusState()
    val shape = controlShape(10.dp)
    val scale by focusScale(f.value, 1.08f, "chipScale")
    val bg = when { !enabled -> p.surface; f.value -> p.accentSoft; selected -> p.accentSoft; else -> p.surfaceHigh }
    val fg = when { !enabled -> p.textTertiary; selected || f.value -> p.accent; else -> p.textSecondary }
    Box(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(bg)
            .then(if (selected || f.value) Modifier.border(1.5.dp, p.accent, shape) else Modifier)
            .then(
                when {
                    enabled -> Modifier.focusControl(f, onClick).noRippleClickable(onClick = onClick)
                    focusableWhenDisabled -> Modifier.focusControl(f) {}
                    else -> Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            glyph?.let { GamepadGlyph(it, fg, tccTextStyle()) }
            Text(text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, style = tccTextStyle())
        }
    }
}

/** Gap kept between a focused card (border and focus scale included) and the top/bottom edge of the scrolling pane. */
internal val FOCUS_SCROLL_MARGIN = 28.dp

/**
 * [BringIntoViewSpec] that reserves [insetPx] at both edges of the viewport. The default spec counts anything inside
 * `[0, containerSize]` as visible and ignores content padding, so D-pad focus scrolling left the focused card's border
 * flush against the top/bottom of the screen.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class PaddedBringIntoViewSpec(private val insetPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val leadingEdge = offset - insetPx
        val trailingEdge = offset + size - (containerSize - insetPx)
        return when {
            leadingEdge >= 0 && trailingEdge <= 0 -> 0f
            // Taller than the padded window: leave it where it is rather than jitter between edges.
            leadingEdge < 0 && trailingEdge > 0 -> 0f
            abs(leadingEdge) < abs(trailingEdge) -> leadingEdge
            else -> trailingEdge
        }
    }
}

/**
 * Provides a [PaddedBringIntoViewSpec] to every scrollable inside [content] (vertical panes and horizontal chip rows),
 * so D-pad focus never parks the first/last item flush against the edge where its focus ring and scale get clipped.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaddedBringIntoView(margin: Dp = FOCUS_SCROLL_MARGIN, content: @Composable () -> Unit) {
    val marginPx = with(LocalDensity.current) { margin.toPx() }
    val spec = remember(marginPx) { PaddedBringIntoViewSpec(marginPx) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** Built-in looks in alphabetical order of their display names (locale-aware), for every look list in the companion. */
@Composable
internal fun sortedLooks(): List<TccUiLook> {
    val res = LocalContext.current.resources
    return remember(res.configuration) {
        val collator = Collator.getInstance(res.configuration.locales[0])
        TccUiLook.entries.sortedWith(compareBy(collator) { res.getString(it.labelRes) })
    }
}

/** Sorts option pairs by their label resource's text (locale-aware). */
@Composable
internal fun <T> sortedByLabel(options: List<Pair<T, Int>>): List<Pair<T, Int>> {
    val res = LocalContext.current.resources
    return remember(options, res.configuration) {
        val collator = Collator.getInstance(res.configuration.locales[0])
        options.sortedWith(compareBy(collator) { res.getString(it.second) })
    }
}

/**
 * A single-line text field that works like a button on the gamepad. D-pad focus lands on the field without entering
 * it, so up/down keep moving through the screen. A / center / Enter (or a tap) starts editing and opens the keyboard.
 * While editing, D-pad up/down or B / Back stop editing and hand focus back to the field instead of leaving the
 * screen. A raw text field would trap the D-pad (it moves the cursor) and let B close the companion.
 */
@Composable
internal fun GamepadTextField(
    value: String,
    onValueChange: (String) -> Unit,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    verticalPadding: Dp = 10.dp,
) {
    var editing by remember { mutableStateOf(false) }
    var fieldHadFocus by remember { mutableStateOf(false) }
    val outer = focusState()
    val outerRequester = remember { FocusRequester() }
    val fieldRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = controlShape(10.dp)
    val active = outer.value || editing
    fun stopEditing() {
        editing = false
        keyboard?.hide()
        runCatching { outerRequester.requestFocus() }
    }
    LaunchedEffect(editing) {
        if (editing) {
            runCatching { fieldRequester.requestFocus() }
            keyboard?.show()
        }
    }
    // Newer Android routes Back through the back dispatcher rather than key events; catch it there too.
    BackHandler(enabled = editing) { stopEditing() }
    Box(
        modifier.clip(shape)
            .background(if (active) p.surfaceHigh else p.surfaceHigh.copy(alpha = 0.5f))
            .border(if (active) 1.5.dp else 1.dp, if (active) p.accent else p.border, shape)
            .focusRequester(outerRequester)
            .focusControl(outer) { editing = true }
            .padding(horizontal = 12.dp, vertical = verticalPadding),
    ) {
        if (value.isEmpty() && placeholder != null) Text(placeholder, color = p.textTertiary, style = textStyle)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(p.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth()
                .focusRequester(fieldRequester)
                // Only reachable while editing, so D-pad navigation never lands inside the text.
                .focusProperties { canFocus = editing }
                .onFocusChanged {
                    // Touching elsewhere ends editing too.
                    if (fieldHadFocus && !it.isFocused) editing = false
                    fieldHadFocus = it.isFocused
                }
                .onPreviewKeyEvent { e ->
                    when (e.key) {
                        // Consume both down and up so Back never reaches the activity.
                        Key.DirectionUp, Key.DirectionDown, Key.Back, Key.ButtonB, Key.Escape -> {
                            if (e.type == KeyEventType.KeyUp) stopEditing()
                            true
                        }
                        else -> false
                    }
                },
        )
        // While not editing, a tap anywhere on the field starts editing (the disabled text field would swallow it).
        if (!editing) Box(Modifier.matchParentSize().noRippleClickable { editing = true })
    }
}

/**
 * Scrolls this whole element into view (with the padded margins) whenever focus lands anywhere inside it. For
 * multi-control cards, so moving onto a card's buttons shows the entire card, not just the row of buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.bringIntoViewOnFocus(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged { if (it.hasFocus) scope.launch { requester.bringIntoView() } }
}

/**
 * D-pad handling for a scrolling content pane, run after the focused control had its chance (onKeyEvent, so reorder
 * lists and text fields keep their own D-pad use):
 * - Up / Down move focus as usual; when there's nothing further that way, the pane scrolls to its very top / bottom, so
 *   headings and other non-focusable content above the first control (or below the last) still come into view.
 * - Left moves to a control on the same row (e.g. Edit to Apply); otherwise it goes to [onLeaveLeft] (the rail) rather
 *   than jumping to whatever control happens to be nearest on another row.
 */
@Composable
internal fun Modifier.paneDpadNavigation(scroll: ScrollState, onLeaveLeft: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val tracker = LocalFocusedBounds.current
    return onKeyEvent { e ->
        val direction = when (e.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            else -> return@onKeyEvent false
        }
        if (e.type == KeyEventType.KeyDown) {
            if (direction == FocusDirection.Left) {
                val before = tracker?.rect
                val leaving = tracker?.lastInPane
                val scrollBefore = scroll.value
                val moved = focusManager.moveFocus(direction)
                val after = tracker?.rect
                val sameRow = moved && before != null && after != null && after != before &&
                    after.top < before.bottom && after.bottom > before.top
                if (!sameRow) {
                    // The probe move may have landed on (and scrolled to) a control on another row; undo both, so
                    // Right from the rail returns to the control actually left and the pane doesn't jump.
                    tracker?.lastInPane = leaving
                    scope.launch { scroll.scrollTo(scrollBefore) }
                    onLeaveLeft()
                }
            } else if (!focusManager.moveFocus(direction)) {
                scope.launch { scroll.animateScrollTo(if (direction == FocusDirection.Up) 0 else scroll.maxValue) }
            }
        }
        // Handled here (moved, scrolled or sent to the rail), so default navigation doesn't move focus a second time.
        true
    }
}
