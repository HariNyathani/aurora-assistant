package app.hapi.companion.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.hapi.companion.R
import app.hapi.companion.ui.glass.AssistantMark
import app.hapi.companion.ui.glass.GlassSurface
import app.hapi.companion.ui.glass.SelectionDot
import app.hapi.companion.ui.theme.GlassMotion
import app.hapi.companion.ui.theme.HapiTypography
import app.hapi.companion.ui.theme.aurora
import app.hapi.companion.ui.theme.hapi
import app.hapi.protocol.wire.PiSelectedModel

/**
 * The one combined model · effort capsule that lives inside the composer.
 *
 * Glass pill with the assistant spark, the model name and a compact effort
 * token. It deliberately presents only confirmed values (see
 * [piCapsuleParts]); verification/unknown states read as a quiet status pill
 * rather than inventing a selection.
 */
@Composable
internal fun PiConfigurationCapsule(
    state: PiConfigurationUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emptyLabel: String? = null,
) {
    val aurora = MaterialTheme.aurora
    val parts = piCapsuleParts(
        state,
        stringResource(R.string.pi_verify_configuration),
        stringResource(R.string.pi_verifying),
    )
    val label = if (state.actual?.model == null && emptyLabel != null) PiCapsuleParts(emptyLabel, null) else parts
    val identity = state.actual?.model
    val fullDescription = if (identity != null) {
        stringResource(R.string.pi_config_description, "${label.model} · ${identity.provider}/${identity.modelId}")
    } else {
        stringResource(R.string.pi_config_description, label.model)
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.965f else 1f,
        animationSpec = GlassMotion.spring,
        label = "capsule-scale",
    )
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = fullDescription }
            .testTag("pi-config-capsule"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // Visual pill is deliberately shorter than the 48dp row so it
            // breathes inside the composer; the outer Box keeps the full
            // accessible touch target.
            modifier = Modifier
                .heightIn(min = 38.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(aurora.chipFill, aurora.selectionFill.copy(alpha = aurora.selectionFill.alpha * 0.75f)),
                    ),
                )
                .border(
                    1.dp,
                    Brush.linearGradient(listOf(aurora.selectionRim, aurora.chipRim, aurora.rimBottom)),
                    CircleShape,
                )
                .padding(start = 9.dp, end = 6.dp),
        ) {
            if (state.pending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 1.7.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                AssistantMark(size = 16.dp, halo = false)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = label.model,
                style = HapiTypography.rowSubtitle.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            label.effort?.let { effort ->
                Spacer(Modifier.width(5.dp))
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(aurora.selectionFill)
                        .border(1.dp, aurora.selectionRim.copy(alpha = 0.55f), CircleShape)
                        .padding(horizontal = 6.dp, vertical = 1.5.dp),
                ) {
                    Text(
                        text = effort,
                        style = HapiTypography.caption.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.3.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                painter = painterResource(R.drawable.ic_sym_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** Persistent explanation: retry is an explicit read, never a mutation or message resend. */
@Composable
internal fun PiConfigurationRecovery(
    state: PiConfigurationUiState,
    onVerify: () -> Unit,
    onRetryCatalog: () -> Unit,
    onNewConversation: (() -> Unit)? = null,
) {
    val blocked = piDeliveryBlocked(state)
    if (!blocked && state.catalogFailure == null && state.result !is PiConfigurationResult.Partial) return
    val aurora = MaterialTheme.aurora
    val result = state.result
    val message = when {
        state.pending && blocked -> stringResource(R.string.pi_config_pending_notice)
        state.outcomeUnknown -> (result as? PiConfigurationResult.Unknown)?.let { piFailureMessageRes(it.failure) }
            ?.let { stringResource(it) } ?: stringResource(R.string.pi_error_unknown)
        state.requiresReconciliation -> stringResource(R.string.pi_config_verify_notice)
        result is PiConfigurationResult.Partial -> stringResource(piPartialMessageRes(result.failure))
        else -> stringResource(R.string.pi_catalog_unavailable)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.error.copy(alpha = if (aurora.isDark) 0.14f else 0.07f),
                        aurora.chipFill,
                    ),
                ),
            )
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("pi-config-recovery"),
        ) {
            Text(message, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
            if (state.outcomeUnknown) {
                (result as? PiConfigurationResult.Unknown)?.stage?.let(::piUnknownStageMessageRes)?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            state.catalogFailure?.let {
                Text(
                    stringResource(piFailureMessageRes(it)),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (blocked && !state.pending) {
                    TextButton(onClick = onVerify, modifier = Modifier.testTag("pi-verify")) {
                        Text(stringResource(R.string.pi_retry_verification))
                    }
                }
                if (state.catalogFailure != null && !state.catalogLoading && !state.pending) {
                    TextButton(onClick = onRetryCatalog, modifier = Modifier.testTag("pi-catalog-retry")) {
                        Text(stringResource(R.string.pi_retry_models))
                    }
                }
                if (state.outcomeUnknown && onNewConversation != null && !state.pending) {
                    // Cached inactivity is not proof the old wrapper exited, so
                    // this conversation stays blocked. A fresh independent
                    // conversation is the supported way out (R09).
                    TextButton(onClick = onNewConversation, modifier = Modifier.testTag("pi-new-conversation")) {
                        Text(stringResource(R.string.pi_start_new_conversation))
                    }
                }
            }
        }
    }
}

/**
 * Configure / Model / Effort sheet. A dimmed glass sheet over the conversation:
 * the custom high-contrast grabber fixes the R15 low-contrast system handle,
 * and every picker row is a real glass card rather than a Material list item.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PiConfigurationSheet(
    state: PiConfigurationUiState,
    onDismiss: () -> Unit,
    onOpenDraft: () -> Unit,
    onSelectModel: (PiSelectedModel) -> Unit,
    onSelectEffort: (String) -> Unit,
    onApply: () -> Unit,
    onVerify: () -> Unit,
    onRetryCatalog: () -> Unit,
    onNewConversation: (() -> Unit)? = null,
    onStop: () -> Unit = {},
    /** CFG-02: explicit resume-then-apply for an inactive session. */
    onResumeApply: () -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf("configure") }
    var query by rememberSaveable { mutableStateOf("") }
    val aurora = MaterialTheme.aurora
    val isDark = aurora.isDark
    val catalogFailure = state.catalogFailure
    val loadingDescription = stringResource(R.string.pi_loading_models)
    ModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Pending work is not discarded or canceled by leaving the sheet. The
        // operation keeps running and the durable journal remains authoritative.
        onDismissRequest = onDismiss,
        containerColor = if (isDark) Color(0xFF0A0C18) else Color(0xFFF6F7FC),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        scrimColor = aurora.scrim,
        // R15: never rely on the pale system handle alone.
        dragHandle = { SheetHandle() },
        modifier = Modifier.testTag("pi-config-sheet"),
    ) {
        Box(Modifier.fillMaxWidth()) {
            // Must live inside the sheet content: this is the dialog window
            // whose bars need the appearance flags, not the activity window.
            SheetSystemBars(isDark)
            SheetAura()
            BackHandler(enabled = page != "configure") { page = "configure" }
            Column(
                Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                when (page) {
                    "models" -> ModelPickerPage(
                        state = state,
                        query = query,
                        onQueryChange = { query = it },
                        catalogFailure = catalogFailure,
                        loadingDescription = loadingDescription,
                        onRetryCatalog = onRetryCatalog,
                        onBack = { page = "configure" },
                        onSelect = { identity ->
                            onSelectModel(identity)
                            page = "configure"
                        },
                    )
                    "effort" -> EffortPickerPage(
                        state = state,
                        onBack = { page = "configure" },
                        onSelect = { effort ->
                            onSelectEffort(effort)
                            page = "configure"
                        },
                    )
                    else -> ConfigurePage(
                        state = state,
                        loadingDescription = loadingDescription,
                        onDismiss = onDismiss,
                        onOpenDraft = onOpenDraft,
                        onApply = onApply,
                        onVerify = onVerify,
                        onRetryCatalog = onRetryCatalog,
                        onNewConversation = onNewConversation,
                        onStop = onStop,
                        onResumeApply = onResumeApply,
                        onOpenPage = { page = it },
                    )
                }
            }
        }
    }
}

// ── Configure page ──────────────────────────────────────────────────────────

@Composable
private fun ConfigurePage(
    state: PiConfigurationUiState,
    loadingDescription: String,
    onDismiss: () -> Unit,
    onOpenDraft: () -> Unit,
    onApply: () -> Unit,
    onVerify: () -> Unit,
    onRetryCatalog: () -> Unit,
    onNewConversation: (() -> Unit)?,
    onStop: () -> Unit,
    onResumeApply: () -> Unit,
    onOpenPage: (String) -> Unit,
) {
    val aurora = MaterialTheme.aurora
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            AssistantMark(size = 30.dp, halo = false)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.pi_configure),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.pi_configure_subtitle),
                    style = HapiTypography.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.actual?.thinking == true) {
                TextButton(onClick = onStop, modifier = Modifier.testTag("pi-config-stop")) {
                    Text(stringResource(R.string.pi_stop_current_turn))
                }
            }
        }
        PiConfigurationRecovery(state, onVerify, onRetryCatalog, onNewConversation)
        val partial = state.result as? PiConfigurationResult.Partial
        if (partial != null) {
            val actual = partial.actual
            Text(
                stringResource(
                    R.string.pi_actual_config,
                    actual.model?.let { piModelQualifiedLabel(it, state.catalog) } ?: stringResource(R.string.pi_unknown),
                    actual.effort?.let(::piEffortName) ?: stringResource(R.string.pi_unavailable),
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 6.dp).testTag("pi-partial-actual"),
            )
            Text(
                stringResource(piPartialMessageRes(partial.failure)),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (state.stale) {
            Text(
                stringResource(R.string.pi_stale),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (state.actual?.thinking == true) {
            Text(
                stringResource(R.string.pi_config_generating),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else if (state.actual?.active == false) {
            Text(
                stringResource(R.string.pi_config_inactive),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        (state.result as? PiConfigurationResult.Rejected)?.let {
            Text(
                stringResource(piFailureMessageRes(it.failure)),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val draft = state.draft
        if (draft != null) {
            if (state.catalogLoading) {
                Text(
                    text = loadingDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("pi-config-catalog-loading"),
                )
            }
            val modelLabel = piModelQualifiedLabel(draft.model, state.catalog)
            ConfigRow(
                title = stringResource(R.string.pi_model),
                value = modelLabel,
                description = stringResource(
                    R.string.pi_config_identity,
                    piModelName(draft.model, state.catalog),
                    draft.model.provider,
                    draft.model.modelId,
                ),
                enabled = !state.pending,
                tag = "pi-config-model",
                leading = { AssistantMark(size = 22.dp, halo = false) },
            ) { onOpenPage("models") }
            val capability = state.draftCapability
            if (capability is PiCapability.Reasoning && state.supportedEfforts.isNotEmpty()) {
                ConfigRow(
                    title = stringResource(R.string.pi_effort),
                    value = draft.effort?.let(::piEffortName) ?: stringResource(R.string.pi_choose_effort),
                    enabled = !state.pending,
                    tag = "pi-config-effort",
                    leading = {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(aurora.selectionFill)
                                .border(1.dp, aurora.selectionRim, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            SelectionDot(size = 7.dp)
                        }
                    },
                ) { onOpenPage("effort") }
            } else {
                val text = when (capability) {
                    PiCapability.NonReasoning -> R.string.pi_effort_not_configurable
                    PiCapability.Unknown -> R.string.pi_effort_unknown
                    else -> R.string.pi_effort_unavailable
                }
                Text(
                    stringResource(text),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            val validEffort = capability?.acceptsEffort(draft.effort) == true
            val noChange = state.draftIsEffective && validEffort
            val inactive = state.actual?.active == false
            val doneEnabled = !state.pending && !state.stale && !state.requiresReconciliation &&
                !state.outcomeUnknown && (noChange || (!state.catalogLoading && state.catalogFailure == null)) &&
                validEffort && state.actual?.active == true && state.actual.thinking.not()
            if (inactive && !state.pending && !state.outcomeUnknown && !state.stale) {
                // CFG-02: an ordinary inactive conversation recovers through one
                // explicit action — resume, then apply — instead of a dead Done.
                GlassGradientAction(
                    text = stringResource(R.string.pi_config_resume_apply),
                    enabled = validEffort && !state.catalogLoading,
                    pending = state.pending,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp).testTag("pi-config-resume-apply"),
                    onClick = onResumeApply,
                )
            } else {
                GlassGradientAction(
                    text = stringResource(if (state.pending) R.string.pi_applying else R.string.pi_done),
                    enabled = doneEnabled,
                    pending = state.pending,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp).testTag("pi-config-done"),
                    onClick = onApply,
                )
            }
        } else if (!state.pending && !state.outcomeUnknown && !state.requiresReconciliation) {
            // No dead "Configure" button: when a draft cannot exist yet, say
            // exactly why and offer the one real action. Pending/unknown/
            // unresolved states are already explained by the recovery banner
            // above with their own actions.
            when {
                state.catalogLoading -> ConfigurePendingRow(text = loadingDescription, tag = "pi-config-opening-loading")
                state.catalogFailure != null -> {
                    Text(
                        stringResource(piFailureMessageRes(state.catalogFailure)),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    TextButton(
                        onClick = onRetryCatalog,
                        enabled = !state.pending,
                        modifier = Modifier.testTag("pi-config-opening-retry"),
                    ) { Text(stringResource(R.string.pi_retry_models)) }
                }
                state.actual == null -> {
                    Text(
                        stringResource(R.string.pi_config_waiting),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    TextButton(
                        onClick = onOpenDraft,
                        enabled = !state.pending,
                        modifier = Modifier.testTag("pi-config-opening-retry"),
                    ) { Text(stringResource(R.string.pi_retry)) }
                }
                else -> {
                    // Local New Chat with no saved or authoritative default:
                    // do not preselect catalog order. Open the existing model
                    // picker so the first selection is explicit.
                    if (state.catalog.isNotEmpty()) {
                        TextButton(
                            onClick = { onOpenPage("models") },
                            modifier = Modifier.padding(top = 8.dp).testTag("pi-config-choose-model"),
                        ) { Text(stringResource(R.string.new_chat_choose_model)) }
                    } else {
                        TextButton(onClick = onOpenDraft, modifier = Modifier.padding(top = 8.dp)) {
                            Text(stringResource(R.string.pi_configure))
                        }
                    }
                }
            }
        } else if (state.pending && state.draft == null) {
            ConfigurePendingRow(text = stringResource(R.string.pi_applying), tag = "pi-config-opening-pending")
        }
        if ((state.stale || state.result is PiConfigurationResult.Rejected) && !state.pending && !state.outcomeUnknown) {
            TextButton(onClick = onOpenDraft) { Text(stringResource(R.string.pi_reload_settings)) }
        }
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("pi-config-dismiss"),
        ) {
            Text(stringResource(if (state.pending) R.string.pi_close else R.string.pi_cancel))
        }
    }
}

@Composable
private fun ConfigRow(
    title: String,
    value: String,
    description: String? = null,
    enabled: Boolean,
    tag: String,
    leading: @Composable (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val aurora = MaterialTheme.aurora
    GlassSurface(
        shape = RoundedCornerShape(18.dp),
        shadow = false,
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .then(
                    if (description != null) {
                        Modifier.semantics { contentDescription = "$title: $description" }
                    } else {
                        Modifier
                    },
                )
                .testTag(tag)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.let {
                it()
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title.uppercase(),
                    style = HapiTypography.overline,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_sym_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.7f else 0.3f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ── Model picker ────────────────────────────────────────────────────────────

@Composable
private fun ModelPickerPage(
    state: PiConfigurationUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    catalogFailure: PiConfigurationFailure?,
    loadingDescription: String,
    onRetryCatalog: () -> Unit,
    onBack: () -> Unit,
    onSelect: (PiSelectedModel) -> Unit,
) {
    SheetHeader(title = stringResource(R.string.pi_model), onBack = onBack, backTag = "pi-picker-back")
    GlassSearchField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = stringResource(R.string.pi_model_search),
        tag = "pi-model-search",
    )
    if (catalogFailure != null && state.catalog.isNotEmpty()) {
        Text(
            stringResource(piFailureMessageRes(catalogFailure)),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = onRetryCatalog) { Text(stringResource(R.string.pi_retry_models)) }
    }
    when {
        state.catalogLoading && state.catalog.isEmpty() -> {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    Modifier.semantics { contentDescription = loadingDescription },
                )
            }
        }
        catalogFailure != null && state.catalog.isEmpty() -> {
            Text(stringResource(piFailureMessageRes(catalogFailure)), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetryCatalog) { Text(stringResource(R.string.pi_retry_models)) }
        }
        else -> {
            val models = remember(state.catalog, query) { searchPiModels(state.catalog, query) }
            if (models.isEmpty()) {
                Text(
                    stringResource(R.string.pi_no_models),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .selectableGroup()
                    .testTag("pi-model-list"),
            ) {
                models.groupBy { it.provider }.forEach { (provider, entries) ->
                    item(key = "provider:$provider") {
                        Text(
                            text = provider.uppercase(),
                            style = HapiTypography.overline,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 18.dp, bottom = 6.dp, start = 4.dp)
                                .semantics { heading() },
                        )
                    }
                    items(entries, key = { "model:${it.provider}/${it.modelId}" }) { model ->
                        val identity = PiSelectedModel(model.provider, model.modelId)
                        val displayName = model.name?.takeIf { it.isNotBlank() } ?: model.modelId
                        val description = stringResource(
                            R.string.pi_config_identity,
                            displayName,
                            model.provider,
                            model.modelId,
                        )
                        ModelRow(
                            displayName = displayName,
                            subtitle = "${model.provider} · ${model.modelId}",
                            selected = state.draft?.model == identity,
                            description = description,
                            tag = "pi-model-${model.provider}/${model.modelId}",
                        ) { onSelect(identity) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(
    displayName: String,
    subtitle: String,
    selected: Boolean,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    val aurora = MaterialTheme.aurora
    val shape = RoundedCornerShape(16.dp)
    // Unselected rings carry the control state: white glass rim is invisible
    // on the light sheet, so use an ink outline with a slightly heavier stroke.
    val radioOutline = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (aurora.isDark) 0.55f else 0.62f)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(shape)
            .background(
                if (selected) {
                    Brush.verticalGradient(listOf(aurora.selectionFill, aurora.selectionFill.copy(alpha = 0.55f)))
                } else {
                    Brush.verticalGradient(listOf(aurora.chipFill, aurora.chipFill.copy(alpha = 0.4f)))
                },
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    if (selected) listOf(aurora.selectionRim, aurora.rimBottom)
                    else listOf(aurora.chipRim, aurora.rimBottom),
                ),
                shape,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .testTag(tag)
            .heightIn(min = 58.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = HapiTypography.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primary else aurora.chipFill)
                .border(
                    if (selected) 1.dp else 1.5.dp,
                    if (selected) Color.Transparent else radioOutline,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_sym_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

// ── Effort picker ───────────────────────────────────────────────────────────

@Composable
private fun EffortPickerPage(
    state: PiConfigurationUiState,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    // Seven native levels plus 200% text can exceed the sheet; keep the list
    // scrollable rather than clipping lower rows.
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .verticalScroll(rememberScrollState())
            .selectableGroup(),
    ) {
        SheetHeader(title = stringResource(R.string.pi_effort), onBack = onBack, backTag = "pi-picker-back")
        state.supportedEfforts.forEach { effort ->
            val selected = state.draft?.effort == effort
            val aurora = MaterialTheme.aurora
            val shape = RoundedCornerShape(16.dp)
            val radioOutline = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (aurora.isDark) 0.55f else 0.62f)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(shape)
                    .background(
                        if (selected) {
                            Brush.verticalGradient(listOf(aurora.selectionFill, aurora.selectionFill.copy(alpha = 0.5f)))
                        } else {
                            Brush.verticalGradient(listOf(aurora.chipFill, aurora.chipFill.copy(alpha = 0.4f)))
                        },
                    )
                    .border(
                        1.dp,
                        if (selected) aurora.selectionRim else aurora.chipRim,
                        shape,
                    )
                    .selectable(selected = selected, role = Role.RadioButton) { onSelect(effort) }
                    .testTag("pi-effort-$effort")
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = piEffortName(effort),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    SelectionDot(size = 14.dp)
                } else {
                    Box(
                        Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, radioOutline, CircleShape),
                    )
                }
            }
        }
    }
}

// ── Chrome ──────────────────────────────────────────────────────────────────

@Composable
private fun androidx.compose.foundation.layout.BoxScope.SheetAura() {
    val aurora = MaterialTheme.aurora
    // Starts exactly at the sheet's container color (transparent overlay) so
    // the drag-handle slot above and this content cannot meet at a hard edge.
    // Fixed-pixel radial centers previously made the content lighter than the
    // handle immediately from its first row.
    Box(
        Modifier
            .matchParentSize()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.32f to aurora.orbPrimary.copy(alpha = 0.035f),
                    0.72f to aurora.orbTertiary.copy(alpha = 0.030f),
                    1f to Color.Transparent,
                ),
            ),
    )
}

/** R15: a custom, always-visible grabber in addition to the system gesture pill. */
@Composable
private fun SheetHandle() {
    val aurora = MaterialTheme.aurora
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp)
            .height(22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(
                    Brush.horizontalGradient(
                        if (aurora.isDark) {
                            listOf(aurora.rimTop, aurora.rimTop.copy(alpha = 0.35f), aurora.rimTop)
                        } else {
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            )
                        },
                    ),
                ),
        )
    }
}

@Composable
private fun SheetHeader(title: String, onBack: () -> Unit, backTag: String) {
    Column(Modifier.padding(bottom = 8.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag(backTag).heightIn(min = 44.dp)) {
            Text(stringResource(R.string.pi_back_configure))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }.padding(bottom = 10.dp),
        )
    }
}

@Composable
private fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    tag: String,
) {
    val aurora = MaterialTheme.aurora
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = HapiTypography.body.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(aurora.chipFill, aurora.chipFill.copy(alpha = 0.5f))))
            .border(1.dp, aurora.chipRim, shape)
            .testTag(tag)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_sym_search),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = HapiTypography.body.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                    inner()
                }
            }
        },
    )
}

/**
 * The sheet's primary action: a saturated gradient while valid, quiet glass
 * while not. Kept local to the sheet so its enabled/pending semantics match
 * the pre-existing tests exactly.
 */
@Composable
private fun ConfigurePendingRow(text: String, tag: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .testTag(tag),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GlassGradientAction(
    text: String,
    enabled: Boolean,
    pending: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val aurora = MaterialTheme.aurora
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.98f else 1f,
        animationSpec = GlassMotion.spring,
        label = "done-scale",
    )
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (enabled) {
                    Brush.linearGradient(listOf(aurora.brandStart, aurora.brandEnd))
                } else {
                    Brush.verticalGradient(listOf(aurora.chipFill, aurora.chipFill.copy(alpha = 0.6f)))
                },
            )
            .border(
                1.dp,
                if (enabled) Color.Transparent else aurora.chipRim,
                RoundedCornerShape(18.dp),
            )
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * ModalBottomSheet is hosted in a dialog window. The activity's system-bar
 * flags do not propagate to that window, which can leave dark status icons on
 * the dark sheet (or a white gesture handle on the light one). Call this from
 * inside the sheet content so [LocalView]'s parent chain reaches the dialog
 * window, then apply the same scheme directly to it.
 */
@Composable
private fun SheetSystemBars(dark: Boolean) {
    val view = LocalView.current
    SideEffect {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null && parent !is DialogWindowProvider) parent = parent.parent
        val window = (parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}
