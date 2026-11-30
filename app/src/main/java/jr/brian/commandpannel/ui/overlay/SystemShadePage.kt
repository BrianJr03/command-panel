package jr.brian.commandpannel.ui.overlay

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ShadeNotification
import jr.brian.commandpannel.system.SystemShadeUiState
import jr.brian.commandpannel.ui.components.TccCard
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.pressScale
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.ui.theme.LocalTccColors
import kotlinx.coroutines.delay

/**
 * The panel's System Shade page (#119): the media card on top (when it shows), then the notifications. Touch only, like
 * the rest of the panel. Nothing here drags sideways (dismiss is an X, not a swipe), so the body pager keeps every
 * horizontal swipe. The page is composed only while it shows, so it keeps no state that must outlive a swipe.
 */
@Composable
fun SystemShadePage(
    shade: SystemShadeUiState,
    actions: OverlayActions,
    modifier: Modifier = Modifier,
    media: @Composable (Modifier) -> Unit = {},
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(SystemShadePageModel.TICK_MS)
            now = System.currentTimeMillis()
        }
    }
    val locked = rememberKeyguardLocked(now, shade.notifications)
    val rows = remember(shade.notifications, locked) { SystemShadePageModel.rows(shade.notifications, locked) }
    val body = SystemShadePageModel.body(shade, rows)
    Column(modifier) {
        if (SystemShadePageModel.showMedia(shade)) {
            media(Modifier.fillMaxWidth())
            if (body != ShadeBody.NONE) Spacer(Modifier.height(10.dp))
        }
        if (body != ShadeBody.NONE) {
            TccCard(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    when (body) {
                        ShadeBody.LIST, ShadeBody.EMPTY ->
                            NotificationList(body, rows, shade.ongoingExpanded, now, actions)
                        ShadeBody.ACCESS -> Message(
                            stringResource(R.string.overlay_shade_access),
                            stringResource(R.string.overlay_shade_access_hint),
                            actions,
                        )
                        ShadeBody.BOTH_OFF -> Message(null, stringResource(R.string.overlay_shade_both_off), actions)
                        ShadeBody.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.NotificationList(
    body: ShadeBody,
    rows: List<ShadeRow>,
    ongoingExpanded: Boolean,
    now: Long,
    actions: OverlayActions,
) {
    val colors = LocalTccColors.current
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.overlay_shade_notifications),
            color = colors.tertiary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).debugBounds("shade_header"),
        )
        if (SystemShadePageModel.showClearAll(body, rows)) {
            PageChip(
                stringResource(R.string.overlay_shade_clear_all), lit = false,
                modifier = Modifier.debugBounds("shade_clear_all"),
            ) { actions.clearShadeNotifications() }
        }
    }
    if (body == ShadeBody.EMPTY) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.overlay_shade_empty),
                color = colors.secondary, fontSize = 15.sp, modifier = Modifier.debugBounds("shade_empty"),
            )
        }
        return
    }
    Spacer(Modifier.height(6.dp))
    val sections = SystemShadePageModel.sections(rows, ongoingExpanded)
    // Vertical only, so the pager still turns on a sideways swipe. Rows are keyed so a dismiss doesn't reuse its slot,
    // and animateItem slides the rows below the accordion (#124) as it opens and closes.
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth().clipToBounds().debugBounds("shade_list"),
        contentPadding = PaddingValues(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(sections.clearable, key = { _, row -> row.notification.key }) { index, row ->
            NotificationRow(row, index, now, actions, Modifier.animateItem())
        }
        if (sections.showOngoingHeader) {
            item(key = ONGOING_HEADER_KEY) {
                OngoingHeader(sections.ongoing.size, sections.expanded, Modifier.animateItem()) {
                    actions.setShadeOngoingExpanded(!sections.expanded)
                }
            }
        }
        val offset = sections.clearable.size
        itemsIndexed(sections.ongoingShown, key = { _, row -> row.notification.key }) { index, row ->
            NotificationRow(row, offset + index, now, actions, Modifier.animateItem())
        }
    }
}

/** The list key of the "Ongoing" header; notification keys never take this form. */
private const val ONGOING_HEADER_KEY = "#ongoing_header"

/**
 * The "Ongoing" accordion's header (#124): styled like a row, with the folded count and a chevron that turns as it
 * opens. A tap anywhere on it opens or closes it.
 */
@Composable
private fun OngoingHeader(count: Int, expanded: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val colors = LocalTccColors.current
    val turn by animateFloatAsState(if (expanded) 180f else 0f, label = "shadeOngoingChevron")
    val toggleLabel = stringResource(
        if (expanded) R.string.overlay_shade_ongoing_collapse else R.string.overlay_shade_ongoing_expand,
    )
    Row(
        modifier.fillMaxWidth()
            .debugBounds("shade_ongoing_header")
            .clip(RoundedCornerShape(14.dp))
            .background(colors.fifth)
            .noRippleClickable(onClick = onToggle)
            .semantics { contentDescription = toggleLabel }
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.overlay_shade_ongoing),
            color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        )
        Text(
            " · " + pluralStringResource(R.plurals.overlay_shade_ongoing_count, count, count),
            color = colors.secondary, fontSize = 13.sp, maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Rounded.ExpandMore, contentDescription = null, tint = colors.secondary,
            modifier = Modifier.size(24.dp).rotate(turn),
        )
    }
}

@Composable
private fun NotificationRow(
    row: ShadeRow,
    index: Int,
    now: Long,
    actions: OverlayActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTccColors.current
    val n = row.notification
    Row(
        modifier.fillMaxWidth()
            .debugBounds("shade_row_$index")
            .clip(RoundedCornerShape(14.dp))
            .background(colors.fifth)
            .then(
                if (n.openable) Modifier.noRippleClickable { actions.openShadeNotification(n.key) } else Modifier,
            )
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = if (n.clearable) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(n, actions)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    n.appLabel, color = colors.secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    " · " + ageLabel(SystemShadePageModel.age(n.postTime, now)),
                    color = colors.secondary, fontSize = 12.sp, maxLines = 1,
                )
            }
            if (row.hidden) {
                Text(
                    stringResource(R.string.overlay_shade_contents_hidden),
                    color = colors.primary, fontSize = 14.sp, maxLines = 1,
                )
            } else {
                if (n.title.isNotBlank()) {
                    Text(
                        n.title, color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (n.text.isNotBlank()) {
                    Text(
                        n.text, color = colors.primary, fontSize = 13.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val large = n.largeIconId?.takeUnless { row.hidden }
        if (large != null) {
            val bitmap = remember(large) { actions.shadeImage(large) }
            if (bitmap != null) {
                Spacer(Modifier.width(10.dp))
                Image(
                    bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                )
            }
        }
        if (n.clearable) {
            Box(
                Modifier.debugBounds("shade_dismiss_$index")
                    .pressScale()
                    .size(40.dp)
                    .clip(CircleShape)
                    .noRippleClickable { actions.dismissShadeNotification(n.key) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close, contentDescription = stringResource(R.string.overlay_shade_dismiss),
                    tint = colors.secondary, modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * The app's small icon in a circle, tinted with the notification's color (small icons are monochrome) or the look's
 * accent when that color is unset or would vanish against the look. The app name's first letter when there's no icon.
 */
@Composable
private fun AppIcon(n: ShadeNotification, actions: OverlayActions) {
    val colors = LocalTccColors.current
    val tint = Color(n.color).takeIf {
        n.color != 0 && if (colors.isDark) it.luminance() > 0.08f else it.luminance() < 0.7f
    } ?: colors.accent
    val bitmap = n.smallIconId?.let { id -> remember(id) { actions.shadeImage(id) } }
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(colors.panelBackground),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap.asImageBitmap(), contentDescription = null, colorFilter = ColorFilter.tint(tint),
                modifier = Modifier.size(20.dp),
            )
        } else {
            Text(
                n.appLabel.take(1).uppercase(), color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** A centered message for the access and both-off states, with a way to the companion's System Shade section. */
@Composable
private fun ColumnScope.Message(title: String?, hint: String, actions: OverlayActions) {
    val colors = LocalTccColors.current
    Spacer(Modifier.weight(1f))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (title != null) {
            Text(
                title, color = colors.primary, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center, modifier = Modifier.debugBounds("shade_access"),
            )
        }
        Text(
            hint, color = colors.secondary, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(10.dp))
        PageChip(
            stringResource(R.string.overlay_clustertune_open_companion), lit = false,
            modifier = Modifier.debugBounds("shade_open_companion"),
        ) { actions.launchCompanion(SettingsCategory.SYSTEM_SHADE.key) }
    }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ageLabel(age: ShadeAge): String = when (age) {
    ShadeAge.Now -> stringResource(R.string.overlay_shade_time_now)
    is ShadeAge.Minutes -> stringResource(R.string.overlay_shade_time_minutes, age.n)
    is ShadeAge.Hours -> stringResource(R.string.overlay_shade_time_hours, age.n)
    is ShadeAge.Days -> stringResource(R.string.overlay_shade_time_days, age.n)
}

/**
 * Whether the device is locked, re-read on screen off/on and unlock, on every [tick], and whenever [notifications]
 * change, so private content hides soon after a lock and shows again after an unlock.
 */
@Composable
private fun rememberKeyguardLocked(tick: Long, notifications: List<ShadeNotification>): Boolean {
    val context = LocalContext.current
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var event by remember { mutableStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { event++ }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return remember(tick, notifications, event) { keyguard?.isKeyguardLocked == true }
}
