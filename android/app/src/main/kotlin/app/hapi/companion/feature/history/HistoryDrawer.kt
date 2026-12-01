package app.hapi.companion.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.companion.ui.glass.AssistantMark
import app.hapi.companion.ui.glass.GlassSurface
import app.hapi.companion.ui.glass.GradientButton
import app.hapi.companion.ui.theme.HapiTypography
import app.hapi.companion.ui.theme.aurora

/**
 * Conversation history drawer (Milestone 3A, restyled for the Aurora Glass
 * identity). Pure presentation over the existing session list projection: it
 * renders [SessionRowUi] rows, the existing search result set, archive marker
 * and action callbacks. Opening or dismissing it performs no I/O; the host
 * refreshes the existing list store only when the drawer opens.
 */
@Composable
fun HistoryDrawerContent(
    rows: List<SessionRowUi>,
    searchQuery: String,
    selectedSessionId: String?,
    showArchived: Boolean,
    isNewChatSelected: Boolean,
    isOffline: Boolean,
    onSearchChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (String) -> Unit,
    onShowArchivedChange: (Boolean) -> Unit,
    onOpenAllSessions: () -> Unit,
    onOpenSettings: () -> Unit,
    onRename: (SessionRowUi) -> Unit,
    onReopen: (SessionRowUi) -> Unit,
    onArchive: (SessionRowUi) -> Unit,
    onDelete: (SessionRowUi) -> Unit,
    actionError: String? = null,
    modifier: Modifier = Modifier,
) {
    val searching = searchQuery.isNotBlank()
    val visible = remember(rows, showArchived) {
        visibleHistoryRows(rows, showArchived)
    }
    val sections = remember(visible, searching) {
        if (searching) emptyList() else groupHistoryRows(visible, System.currentTimeMillis())
    }
    var menuRowId by rememberSaveable { mutableStateOf<String?>(null) }
    val aurora = MaterialTheme.aurora

    Box(
        modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(aurora.canvasTop, aurora.canvasBottom)))
            // Glass edge: the drawer is a sheet of the same material as the
            // cards inside it, not a flat panel laid over the conversation.
            .drawBehind {
                drawLine(
                    brush = Brush.verticalGradient(
                        listOf(Color.Transparent, aurora.rimTop, aurora.rimBottom, Color.Transparent),
                    ),
                    start = androidx.compose.ui.geometry.Offset(size.width - 0.5.dp.toPx(), 0f),
                    end = androidx.compose.ui.geometry.Offset(size.width - 0.5.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            },
    ) {
        // A private, quiet aurora inside the drawer so the glass rows have
        // something to refract even over the dimmed conversation.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(aurora.orbPrimary.copy(alpha = 0.30f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(40f, 60f),
                        radius = 720f,
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(aurora.orbTertiary.copy(alpha = 0.18f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(360f, 1500f),
                        radius = 800f,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Background + aurora above fill the entire sheet; only the
                // interactive content respects status/navigation safe areas.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom),
                ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 22.dp, end = 18.dp, top = 22.dp, bottom = 10.dp),
            ) {
                AssistantMark(size = 30.dp, halo = false)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.history_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.history_subtitle),
                        style = HapiTypography.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            GradientButton(
                text = stringResource(R.string.history_new_chat),
                onClick = onNewChat,
                leadingIconRes = R.drawable.ic_sym_add,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("history-new-chat"),
            )
            DrawerSearchField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = stringResource(R.string.history_search_hint),
            )
            Text(
                text = stringResource(R.string.history_search_scope),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp),
            )
            if (actionError != null) {
                DrawerNotice(
                    text = actionError,
                    tone = MaterialTheme.colorScheme.error,
                    tag = "history-error",
                )
            }
            if (isOffline) {
                DrawerNotice(
                    text = stringResource(R.string.history_offline),
                    tone = MaterialTheme.colorScheme.tertiary,
                    tag = "history-offline",
                )
            }

            LazyColumn(modifier = Modifier.weight(1f).testTag("history-list")) {
                if (visible.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(
                                when {
                                    searching -> R.string.history_search_empty
                                    showArchived -> R.string.history_archived_empty
                                    else -> R.string.history_empty
                                },
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                        )
                    }
                } else if (searching) {
                    items(visible, key = { "search:${it.id}" }) { row ->
                        HistoryRow(
                            row = row,
                            selected = row.id == selectedSessionId,
                            menuOpen = menuRowId == row.id,
                            onOpen = { onOpenSession(row.id) },
                            onMenuOpenChange = { open -> menuRowId = if (open) row.id else null },
                            onRename = { onRename(row) },
                            onReopen = { onReopen(row) },
                            onArchive = { onArchive(row) },
                            onDelete = { onDelete(row) },
                        )
                    }
                } else {
                    sections.forEach { (period, members) ->
                        item(key = "header:${period.name}") {
                            HistorySectionHeader(period)
                        }
                        items(members, key = { "row:${it.id}" }) { row ->
                            HistoryRow(
                                row = row,
                                selected = row.id == selectedSessionId,
                                menuOpen = menuRowId == row.id,
                                onOpen = { onOpenSession(row.id) },
                                onMenuOpenChange = { open -> menuRowId = if (open) row.id else null },
                                onRename = { onRename(row) },
                                onReopen = { onReopen(row) },
                                onArchive = { onArchive(row) },
                                onDelete = { onDelete(row) },
                            )
                        }
                    }
                }
            }

            DrawerFooterCapsule(
                showArchived = showArchived,
                onOpenAllSessions = onOpenAllSessions,
                onShowArchivedChange = onShowArchivedChange,
                onOpenSettings = onOpenSettings,
            )
        }
        // Luminous right rim: the drawer is a pane of glass, not a flat panel.
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = 1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.Transparent, aurora.rimTop.copy(alpha = 0.16f)),
                    ),
                ),
        )
    }
}

@Composable
private fun DrawerSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val aurora = MaterialTheme.aurora
    val shape = RoundedCornerShape(16.dp)
    // Dark glass needs a stronger local well than the global chip fill; the
    // search field is an input, not decoration, so it must separate clearly.
    val fieldFill = if (aurora.isDark) Color.White.copy(alpha = 0.11f) else aurora.chipFill
    val fieldRim = if (aurora.isDark) Color.White.copy(alpha = 0.24f) else aurora.chipRim
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = HapiTypography.body.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(fieldFill, fieldFill.copy(alpha = fieldFill.alpha * 0.62f))))
            .border(1.dp, fieldRim, shape)
            .testTag("history-search")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = HapiTypography.body.copy(fontSize = 14.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.history_search_clear),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun DrawerNotice(text: String, tone: Color, tag: String) {
    val aurora = MaterialTheme.aurora
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(tone.copy(alpha = if (aurora.isDark) 0.14f else 0.08f))
            .border(1.dp, tone.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun HistorySectionHeader(period: HistoryPeriod) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 6.dp),
    ) {
        Text(
            text = stringResource(
                when (period) {
                    HistoryPeriod.Today -> R.string.history_today
                    HistoryPeriod.Yesterday -> R.string.history_yesterday
                    HistoryPeriod.PreviousSevenDays -> R.string.history_previous_7_days
                    HistoryPeriod.Earlier -> R.string.history_earlier
                },
            ),
            style = HapiTypography.overline,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(MaterialTheme.aurora.hairline, Color.Transparent),
                    ),
                ),
        )
    }
}

@Composable
private fun HistoryRow(
    row: SessionRowUi,
    selected: Boolean,
    menuOpen: Boolean,
    onOpen: () -> Unit,
    onMenuOpenChange: (Boolean) -> Unit,
    onRename: () -> Unit,
    onReopen: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val unreadLabel = stringResource(R.string.sessions_unread)
    val aurora = MaterialTheme.aurora
    val shape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clip(shape)
                .background(
                    when {
                        selected -> Brush.verticalGradient(
                            listOf(aurora.selectionFill, aurora.selectionFill.copy(alpha = 0.55f)),
                        )
                        else -> Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                    },
                )
                .then(
                    if (selected) Modifier.border(1.dp, aurora.selectionRim.copy(alpha = 0.7f), shape)
                    else Modifier,
                )
                .selectable(selected = selected, role = Role.Button, onClick = onOpen)
                .testTag("history-row-${row.id}")
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            Brush.radialGradient(
                                listOf(Color.White, MaterialTheme.colorScheme.primary),
                            )
                        } else {
                            SolidColor(Color.Transparent)
                        },
                    ),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = row.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold
                    else androidx.compose.ui.text.font.FontWeight.Medium,
                    letterSpacing = 0.sp,
                ),
                modifier = Modifier.weight(1f),
            )
            if (row.unread && !selected) {
                Box(
                    Modifier
                        .padding(start = 6.dp, end = 4.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .semantics { contentDescription = unreadLabel },
                )
            }
        }
        Box {
            IconButton(
                onClick = { onMenuOpenChange(true) },
                modifier = Modifier.testTag("history-actions-${row.id}"),
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.history_conversation_actions),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sessions_action_rename)) },
                    onClick = {
                        onMenuOpenChange(false)
                        onRename()
                    },
                )
                if (!row.summary.active) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sessions_action_reopen)) },
                        onClick = {
                            onMenuOpenChange(false)
                            onReopen()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sessions_action_archive)) },
                    onClick = {
                        onMenuOpenChange(false)
                        onArchive()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sessions_action_delete)) },
                    onClick = {
                        onMenuOpenChange(false)
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun DrawerFooterCapsule(
    showArchived: Boolean,
    onOpenAllSessions: () -> Unit,
    onShowArchivedChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val stacked = LocalDensity.current.fontScale >= 1.8f
    val indicatorAlpha by animateFloatAsState(
        targetValue = if (showArchived) 1f else 0f,
        animationSpec = tween(180),
        label = "drawer-footer-highlight",
    )
    val segments: @Composable (Modifier) -> Unit = { modifier ->
        DrawerFooterSegment(
            label = stringResource(R.string.history_all_sessions),
            icon = painterResource(R.drawable.ic_sym_chat_bubble),
            tag = "history-all-sessions",
            onClick = onOpenAllSessions,
            modifier = modifier,
            stacked = stacked,
        )
        DrawerFooterSegment(
            label = stringResource(R.string.history_archived),
            icon = painterResource(R.drawable.ic_archive),
            tag = "history-archived",
            onClick = { onShowArchivedChange(!showArchived) },
            modifier = modifier,
            stacked = stacked,
            selected = showArchived,
            highlightAlpha = if (stacked) indicatorAlpha else 0f,
        )
        DrawerFooterSegment(
            label = stringResource(R.string.home_settings),
            icon = rememberVectorPainter(Icons.Default.Settings),
            tag = "history-settings",
            onClick = onOpenSettings,
            modifier = modifier,
            stacked = stacked,
        )
    }
    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        shadow = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        val contentModifier = Modifier.fillMaxWidth().padding(3.dp)
        if (stacked) {
            Column(contentModifier) { segments(Modifier.fillMaxWidth()) }
        } else {
            BoxWithConstraints(contentModifier) {
                val segmentWidth = maxWidth / 3
                val indicatorOffset by animateDpAsState(
                    targetValue = if (showArchived) segmentWidth else 0.dp,
                    animationSpec = tween(220),
                    label = "drawer-footer-offset",
                )
                Box(Modifier.matchParentSize()) {
                    FooterIndicator(
                        alpha = indicatorAlpha,
                        modifier = Modifier.offset(x = indicatorOffset).width(segmentWidth).fillMaxHeight(),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    segments(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FooterIndicator(alpha: Float, modifier: Modifier) {
    val aurora = MaterialTheme.aurora
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .padding(2.dp)
            .graphicsLayer { this.alpha = alpha }
            .clip(shape)
            .background(aurora.selectionFill)
            .border(1.dp, aurora.selectionRim.copy(alpha = 0.55f), shape),
    )
}

@Composable
private fun DrawerFooterSegment(
    label: String,
    icon: Painter,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
    stacked: Boolean,
    selected: Boolean = false,
    highlightAlpha: Float = 0f,
) {
    val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val glyph: @Composable () -> Unit = {
        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
    }
    val caption: @Composable (Modifier) -> Unit = { labelModifier ->
        Text(
            text = label,
            modifier = labelModifier,
            style = HapiTypography.caption.copy(
                fontSize = 10.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                letterSpacing = 0.sp,
            ),
            color = contentColor,
            textAlign = if (stacked) TextAlign.Start else TextAlign.Center,
        )
    }
    Box(
        modifier
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                if (selected) this.selected = true
            }
            .testTag(tag),
        contentAlignment = if (stacked) Alignment.CenterStart else Alignment.Center,
    ) {
        if (stacked) {
            FooterIndicator(highlightAlpha, Modifier.matchParentSize())
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                glyph()
                // Give the wrapping label the full width left by the icon and gap.
                caption(Modifier.weight(1f))
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                glyph()
                Spacer(Modifier.height(2.dp))
                caption(Modifier)
            }
        }
    }
}

@Composable
internal fun HistoryDrawerSheet(drawerState: DrawerState, content: @Composable ColumnScope.() -> Unit) {
    ModalDrawerSheet(
        drawerState = drawerState,
        drawerContainerColor = Color.Transparent,
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
        drawerShape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp),
        // The background reaches the physical edges. HistoryDrawerContent
        // applies safeDrawing insets to the interactive column.
        windowInsets = WindowInsets(0, 0, 0, 0),
        content = content,
    )
}

/**
 * Drawer host: collects the existing [SessionListViewModel] and owns the
 * conversation action dialogs (rename/delete confirmations) and the transient
 * action error. It reuses the same store/API calls as the session list; the
 * only new state is the drawer's archived toggle and search box.
 */
@Composable
fun HistoryDrawer(
    viewModel: app.hapi.companion.feature.sessions.SessionListViewModel?,
    selectedSessionId: String?,
    isNewChatSelected: Boolean,
    open: Boolean,
    onNewChat: () -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenAllSessions: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (viewModel == null) return
    val state by viewModel.uiState.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var renameRow by remember { mutableStateOf<SessionRowUi?>(null) }
    var deleteRow by remember { mutableStateOf<SessionRowUi?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(viewModel, query) { viewModel.setSearchQuery(query) }
    LaunchedEffect(open, viewModel) {
        if (open) viewModel.refresh(showIndicator = false)
    }
    LaunchedEffect(viewModel, context) {
        viewModel.errors.collect { error ->
            errorText = when {
                error is app.hapi.companion.feature.sessions.SessionListError.DeleteFailed && error.stillActive ->
                    context.getString(R.string.sessions_error_delete_active)
                error.message != null ->
                    context.getString(R.string.history_action_failed) + ": " + error.message
                else -> context.getString(R.string.history_action_failed)
            }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.reopened.collect { sessionId ->
            errorText = null
            onOpenSession(sessionId)
        }
    }

    HistoryDrawerContent(
        rows = state.rows,
        searchQuery = query,
        selectedSessionId = selectedSessionId,
        showArchived = showArchived,
        isNewChatSelected = isNewChatSelected,
        isOffline = state.isOffline,
        onSearchChange = { query = it },
        onNewChat = onNewChat,
        onOpenSession = onOpenSession,
        onShowArchivedChange = { showArchived = it },
        onOpenAllSessions = onOpenAllSessions,
        onOpenSettings = onOpenSettings,
        onRename = { row ->
            errorText = null
            renameRow = row
        },
        onReopen = { row ->
            errorText = null
            viewModel.reopenSession(row.id)
        },
        onArchive = { row ->
            errorText = null
            viewModel.archiveSession(row.id)
        },
        onDelete = { row ->
            errorText = null
            deleteRow = row
        },
        actionError = errorText,
        modifier = modifier,
    )

    renameRow?.let { row ->
        app.hapi.companion.feature.sessions.RenameSessionDialog(
            initialName = row.summary.metadata?.name ?: row.title,
            onConfirm = { name ->
                viewModel.renameSession(row.id, name)
                renameRow = null
            },
            onDismiss = { renameRow = null },
        )
    }
    deleteRow?.let { row ->
        app.hapi.companion.feature.sessions.DeleteSessionDialog(
            sessionTitle = row.title,
            onConfirm = {
                viewModel.deleteSession(row.id)
                deleteRow = null
            },
            onDismiss = { deleteRow = null },
        )
    }
}
