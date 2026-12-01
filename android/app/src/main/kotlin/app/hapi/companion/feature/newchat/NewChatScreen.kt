package app.hapi.companion.feature.newchat

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import app.hapi.companion.R
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.PiConfigurationCapsule
import app.hapi.companion.feature.chat.PiConfigurationSheet
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.ui.theme.ComposerColumn

/**
 * Local New Chat home and its one lazy first send (Milestone 2B). Opening,
 * typing and local Configure create no session; Send creates the conversation,
 * verifies the effective pair, uploads attachments and posts the message once.
 */
@Composable
fun NewChatScreen(
    viewModel: NewChatViewModel,
    onOpenConversations: () -> Unit,
    onAdvancedSetup: () -> Unit,
    onConversationCreated: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var confirmDiscardDraft by rememberSaveable { mutableStateOf(false) }
    var confirmDiscardSend by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            readLocalAttachment(context, uri)?.let(viewModel::addAttachment)
        }
    }
    // Re-entering New Chat is a fresh local lifecycle: a settled Delivered
    // handoff is cleared, while unknown/pending journals remain recoverable.
    LaunchedEffect(viewModel) { viewModel.enterNewChat() }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is NewChatEvent.Delivered -> onConversationCreated(event.sessionId)
            }
        }
    }
    NewChatContent(
        state = state,
        onOpenConversations = onOpenConversations,
        onNewChat = {
            if (state.hasContent) confirmDiscardDraft = true else viewModel.startNewChat()
        },
        onAdvancedSetup = onAdvancedSetup,
        onTextChange = viewModel::updateText,
        onAddAttachment = { picker.launch(arrayOf("*/*")) },
        onRemoveAttachment = viewModel::removeAttachment,
        onOpenConfiguration = viewModel::openConfiguration,
        onSend = viewModel::sendFirstMessage,
        onRetryFirstSend = viewModel::retryFirstSend,
        onOpenFirstSend = viewModel::openFirstSendConversation,
        onDismissFirstSend = {
            if (state.firstSend?.dismissClearsDraft == true) confirmDiscardSend = true
            else viewModel.dismissFirstSend()
        },
        configureSheet = {
            if (state.configureOpen) {
                PiConfigurationSheet(
                    state = state.config,
                    onDismiss = viewModel::discardConfiguration,
                    onOpenDraft = {
                        viewModel.discardConfiguration()
                        viewModel.openConfiguration()
                    },
                    onSelectModel = viewModel::selectDraftModel,
                    onSelectEffort = viewModel::selectDraftEffort,
                    onApply = viewModel::applyConfiguration,
                    onVerify = {},
                    onRetryCatalog = viewModel::retryCatalog,
                    onNewConversation = null,
                    onStop = {},
                )
            }
        },
    )
    if (confirmDiscardDraft) {
        AlertDialog(
            onDismissRequest = { confirmDiscardDraft = false },
            title = { Text(stringResource(R.string.new_chat_discard_title)) },
            text = { Text(stringResource(R.string.new_chat_discard_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscardDraft = false
                        viewModel.startNewChat()
                    },
                    modifier = Modifier.testTag("new-chat-discard-confirm"),
                ) { Text(stringResource(R.string.new_chat_discard_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardDraft = false }) {
                    Text(stringResource(R.string.new_chat_cancel))
                }
            },
            modifier = Modifier.testTag("new-chat-discard"),
        )
    }
    if (confirmDiscardSend) {
        AlertDialog(
            onDismissRequest = { confirmDiscardSend = false },
            title = { Text(stringResource(R.string.new_chat_discard_send_title)) },
            text = { Text(stringResource(R.string.new_chat_discard_send_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscardSend = false
                        viewModel.dismissFirstSend()
                    },
                    modifier = Modifier.testTag("new-chat-discard-send-confirm"),
                ) { Text(stringResource(R.string.new_chat_discard_attempt)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardSend = false }) {
                    Text(stringResource(R.string.new_chat_cancel))
                }
            },
            modifier = Modifier.testTag("new-chat-discard-send"),
        )
    }
}

/** Stateless local home content; Compose tests/screenshots drive this directly. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewChatContent(
    state: NewChatUiState,
    onOpenConversations: () -> Unit,
    onNewChat: () -> Unit,
    onAdvancedSetup: () -> Unit,
    onTextChange: (String) -> Unit,
    onAddAttachment: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenConfiguration: () -> Unit,
    onSend: () -> Unit = {},
    onRetryFirstSend: () -> Unit = {},
    onOpenFirstSend: () -> Unit = {},
    onDismissFirstSend: () -> Unit = {},
    configureSheet: @Composable () -> Unit = {},
) {
    val attachments = remember(state.attachments) {
        state.attachments.map { attachment ->
            ComposerAttachmentUi(
                id = attachment.id,
                filename = attachment.filename,
                mimeType = attachment.mimeType,
                sizeBytes = attachment.sizeBytes,
                previewBytes = null,
                status = ComposerAttachmentStatus.Ready,
            )
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val readinessMessage = when (state.readiness) {
        FirstSendReadiness.Loading -> R.string.new_chat_loading_setup
        FirstSendReadiness.NeedsSetup -> R.string.new_chat_setup_needed
        FirstSendReadiness.NeedsModel -> R.string.new_chat_model_needed
        else -> null
    }
    val blockedReason = readinessMessage?.let { stringResource(it) } ?: state.firstSend?.reason
        ?: state.firstSend?.let { stringResource(firstSendFallbackReason(it.stage)) }
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // The top bar owns the status bar; the body below owns one bottom
        // inset (IME or navigation bar). Leaving Scaffold's default bottom
        // inset in place would double it with imePadding.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                colors = app.hapi.companion.ui.glass.glassTopAppBarColors(),
                title = {},
                navigationIcon = {
                    app.hapi.companion.ui.glass.GlassIconButton(
                        icon = Icons.Default.Menu,
                        contentDescription = stringResource(R.string.history_open_drawer),
                        onClick = onOpenConversations,
                        modifier = Modifier.padding(start = 10.dp).testTag("new-chat-conversations"),
                    )
                },
                actions = {
                    app.hapi.companion.ui.glass.GlassIconButton(
                        iconRes = R.drawable.ic_sym_add,
                        contentDescription = stringResource(R.string.new_chat_new),
                        onClick = onNewChat,
                        enabled = !state.sending && state.firstSend == null,
                        modifier = Modifier.padding(end = 10.dp).testTag("new-chat-new"),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ),
        ) {
            if (!state.hasContent && !state.sending && state.firstSend == null) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 28.dp),
                    ) {
                        app.hapi.companion.ui.glass.AssistantMark(size = 78.dp)
                        Spacer(Modifier.height(22.dp))
                        Text(
                            text = stringResource(R.string.new_chat_welcome),
                            style = app.hapi.companion.ui.theme.HapiTypography.display.copy(
                                fontSize = 30.sp,
                                lineHeight = 37.sp,
                                brush = Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.onBackground,
                                        MaterialTheme.colorScheme.primary,
                                    ),
                                ),
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("new-chat-welcome"),
                        )
                        if (state.defaultsSettled && !state.defaults.available) {
                            Spacer(Modifier.height(18.dp))
                            Text(
                                stringResource(R.string.new_chat_setup_needed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            TextButton(
                                onClick = onAdvancedSetup,
                                modifier = Modifier.testTag("new-chat-advanced"),
                            ) { Text(stringResource(R.string.new_chat_advanced_setup)) }
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            ComposerColumn {
                Column(Modifier.fillMaxWidth()) {
                    if (state.hasContent && readinessMessage != null) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(readinessMessage), style = MaterialTheme.typography.bodySmall)
                            if (state.readiness == FirstSendReadiness.NeedsSetup) {
                                TextButton(onClick = onAdvancedSetup, modifier = Modifier.testTag("new-chat-advanced")) {
                                    Text(stringResource(R.string.new_chat_advanced_setup))
                                }
                            }
                        }
                    }
                    FirstSendStatus(
                        state = state,
                        onRetry = onRetryFirstSend,
                        onOpen = onOpenFirstSend,
                        onDismiss = onDismissFirstSend,
                    )
                    ChatComposer(
                        state = ComposerUiState(
                            text = state.text,
                            isSending = state.sending,
                            canSteer = false,
                        ),
                        onTextChange = { text, _, _ -> onTextChange(text) },
                        onSend = onSend,
                        onSendSteer = {},
                        onAbort = {},
                        deliveryBlocked = !state.canSend,
                        deliveryBlockedReason = blockedReason,
                        configurationCapsule = {
                            PiConfigurationCapsule(
                                state = state.config,
                                onClick = onOpenConfiguration,
                                emptyLabel = stringResource(R.string.new_chat_choose_model),
                            )
                        },
                        attachments = attachments,
                        onScheduleSelected = null,
                        onAddAttachment = onAddAttachment,
                        onAttachmentRemove = onRemoveAttachment,
                        onAttachmentRetry = {},
                        modifier = Modifier.testTag("new-chat-composer"),
                    )
                }
            }
        }
    }
    configureSheet()
}

@Composable
private fun FirstSendStatus(
    state: NewChatUiState,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val paletteReason = state.firstSend?.reason
    when {
        state.sending -> {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    .testTag("new-chat-send-status"),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(firstSendProgressText(state.firstSend?.stage)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.firstSend != null -> {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .testTag("new-chat-send-status"),
            ) {
                Text(
                    text = when (state.firstSend.stage) {
                        FirstSendStage.Delivered -> stringResource(R.string.new_chat_sent)
                        else -> paletteReason ?: stringResource(firstSendFallbackReason(state.firstSend.stage))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.firstSend.stage == FirstSendStage.Delivered) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("new-chat-send-message"),
                )
                Row {
                    if (state.firstSend.retryable) {
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("new-chat-send-retry"),
                        ) { Text(stringResource(R.string.new_chat_retry_send)) }
                    }
                    if (state.firstSend.openable) {
                        TextButton(
                            onClick = onOpen,
                            modifier = Modifier.testTag("new-chat-send-open"),
                        ) { Text(stringResource(R.string.new_chat_open_conversation)) }
                    }
                    val dismissTag = if (state.firstSend.dismissClearsDraft) {
                        "new-chat-send-discard"
                    } else {
                        "new-chat-send-dismiss"
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag(dismissTag)) {
                        Text(
                            stringResource(
                                if (state.firstSend.dismissClearsDraft) {
                                    R.string.new_chat_discard_attempt
                                } else {
                                    R.string.new_chat_dismiss_send
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

private fun firstSendProgressText(stage: FirstSendStage?): Int = when (stage) {
    FirstSendStage.Sending -> R.string.new_chat_sending
    FirstSendStage.ConfigFailed,
    FirstSendStage.AttachmentsFailed,
    -> R.string.new_chat_verifying
    FirstSendStage.Spawned -> R.string.new_chat_verifying
    else -> R.string.new_chat_preparing
}

private fun firstSendFallbackReason(stage: FirstSendStage?): Int = when (stage) {
    FirstSendStage.SpawnFailed -> R.string.new_chat_spawn_failed
    FirstSendStage.SpawnUnknown -> R.string.new_chat_spawn_unknown
    FirstSendStage.ConfigFailed -> R.string.new_chat_config_failed
    FirstSendStage.AttachmentsFailed -> R.string.new_chat_attachment_failed
    FirstSendStage.SendFailed -> R.string.new_chat_send_failed
    FirstSendStage.SendUnknown -> R.string.new_chat_send_unknown
    FirstSendStage.Delivered -> R.string.new_chat_sent
    FirstSendStage.Sending -> R.string.new_chat_sending
    FirstSendStage.Spawned -> R.string.new_chat_verifying
    FirstSendStage.Preparing -> R.string.new_chat_preparing
    null -> R.string.new_chat_ready
}

/**
 * Reads display metadata and keeps a read grant for a picked document. The
 * bytes stay at the source provider until the first send uploads them.
 */
internal fun readLocalAttachment(context: Context, uri: Uri): LocalDraftAttachment? {
    val resolver: ContentResolver = context.contentResolver
    var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "attachment"
    var size = 0L
    try {
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
    } catch (_: Exception) {
        // Metadata is best-effort; the URI itself is the durable reference.
    }
    try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: SecurityException) {
        // Not a persistable document (camera/photo provider): the reference
        // still works for this process lifetime.
    }
    return LocalDraftAttachment(
        id = NewChatViewModel.newAttachmentId(),
        uri = uri.toString(),
        filename = name,
        mimeType = resolver.getType(uri) ?: "application/octet-stream",
        sizeBytes = size.coerceAtLeast(0L),
    )
}
