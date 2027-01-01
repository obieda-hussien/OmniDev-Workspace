package com.omnidev.workspace.ui.chat

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import com.omnidev.workspace.core.policy.approveButtonLabel
import com.omnidev.workspace.ui.text.baseTextDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.review.ChangeStatus
import com.omnidev.workspace.data.review.TrackedChange
import com.omnidev.workspace.ui.review.ChangeReviewDialog
import com.omnidev.workspace.ui.review.PendingChangesPill
import com.omnidev.workspace.ui.review.ReviewTab
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.domain.engine.RuntimeCopy
import com.omnidev.workspace.domain.engine.ConversationLanguage
import com.omnidev.workspace.domain.engine.ModeSwitchPermissionStore
import com.omnidev.workspace.domain.engine.OmniMode
import com.omnidev.workspace.domain.model.ChatSettings
import com.omnidev.workspace.ui.motion.OmniAnimatedVisibility
import com.omnidev.workspace.ui.motion.OmniIconButton
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import com.omnidev.workspace.ui.companion.ChatCompanionHost
import com.omnidev.workspace.ui.companion.companionViewport
import com.omnidev.workspace.ui.companion.companionActivity
import com.omnidev.workspace.ui.lifecycle.rememberHostResumed
import com.omnidev.workspace.ui.settings.NotificationAutopilotDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel, onNavigateToSettings: () -> Unit = {}, onOpenBrowser: () -> Unit = {}) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var exportSessionId by rememberSaveable { mutableStateOf<Long?>(null) }
    val hostResumed = rememberHostResumed()
    val actionApproval by viewModel.actionConfirmation.request.collectAsStateWithLifecycle()
    val watchSetup by viewModel.whatsAppWatchSetup.collectAsStateWithLifecycle()
    watchSetup?.let { setup ->
        if (setup.sessionId == state.currentSessionId && actionApproval == null) {
            NotificationAutopilotDialog(
                onDismiss = { viewModel.dismissWhatsAppWatchSetup(setup) },
                request = setup.request,
            )
        }
    }
    DisposableEffect(viewModel, hostResumed, state.currentSessionId) {
        viewModel.actionConfirmation.setHostActive(hostResumed)
        onDispose { viewModel.actionConfirmation.setHostActive(false) }
    }
    if (hostResumed) actionApproval?.let { request ->
        AlertDialog(
            onDismissRequest = { viewModel.actionConfirmation.resolve(request, false) },
            title = { val title = "Approve ${request.kind.name.lowercase().replace('_', ' ')}?"; Text(title, style = MaterialTheme.typography.titleLarge.copy(textDirection = baseTextDirection(title))) },
            text = {
                val preview = request.preview
                var remainderStart = 0
                repeat(40) {
                    if (remainderStart < preview.length) {
                        val newline = preview.indexOf('\n', remainderStart)
                        remainderStart = if (newline >= 0) newline + 1 else preview.length
                    }
                }
                val visibleLines = preview.substring(0, remainderStart).lineSequence().take(40)
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    visibleLines.forEach { line ->
                        val separator = listOf(": ", " = ").firstOrNull { it in line }
                        if (separator != null) {
                            val parts = line.split(separator, limit = 2)
                            val label = parts[0] + separator
                            val value = parts.getOrElse(1) { "" }
                            Row(Modifier.fillMaxWidth()) {
                                Text(label, style = MaterialTheme.typography.bodyMedium.copy(textDirection = baseTextDirection(label)))
                                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(textDirection = baseTextDirection(value)))
                            }
                        } else Text(line, style = MaterialTheme.typography.bodyMedium.copy(textDirection = baseTextDirection(line)))
                    }
                    if (remainderStart < preview.length) {
                        val remainder = preview.substring(remainderStart)
                        Text(remainder, style = MaterialTheme.typography.bodyMedium.copy(textDirection = baseTextDirection(remainder)))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.actionConfirmation.resolve(request, true) }) {
                    Text(approveButtonLabel(request.kind))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.actionConfirmation.resolve(request, false) }) { Text("Deny") }
            }
        )
    }
    val context = LocalContext.current
    val drawer = rememberDrawerState(if (state.isDrawerOpen) DrawerValue.Open else DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val historyState = rememberSaveableStateHolder()
    val sessionKey = state.currentSessionId ?: -1L
    val allChanges by viewModel.changeLedger.changes.collectAsStateWithLifecycle()
    val pendingChanges = remember(allChanges, sessionKey) { allChanges.filter { it.sessionKey == sessionKey && it.status == ChangeStatus.PENDING } }
    var reviewInitialTab by rememberSaveable { mutableStateOf(ReviewTab.HISTORY) }
    var showReview by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hostResumed) { if (!hostResumed) showReview = false }
    // Coming back to the screen reconciles any run that died while the app was in the background.
    LaunchedEffect(hostResumed) { if (hostResumed) viewModel.refreshTaskRecovery() }
    if (hostResumed && showReview) ChangeReviewDialog(viewModel.changeLedger, sessionKey, onDismiss = { showReview = false }, initialTab = reviewInitialTab)
    LaunchedEffect(state.isDrawerOpen) { if (state.isDrawerOpen) drawer.open() else drawer.close() }
    LaunchedEffect(drawer.currentValue) { viewModel.setDrawerOpen(drawer.isOpen) }
    val directoryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            viewModel.setTargetContextFromUri(context, uri)
        }
    }
    val attachments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val names = uris.map { uri ->
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val col = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && col >= 0) cursor.getString(col) else null
                } ?: uri.lastPathSegment ?: "Attachment"
            }
            viewModel.addAttachments(uris, names)
        }
    }
    // Keep the result scoped to the conversation which opened the picker, even across recreation.
    var photoPickerSession by rememberSaveable { mutableStateOf<Long?>(null) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val origin = photoPickerSession
        photoPickerSession = null
        if (uri != null && origin != null && origin == (viewModel.uiState.value.currentSessionId ?: -1L)) {
            viewModel.addPhotoAttachment(uri)
        }
    }
    exportSessionId?.let { id ->
        SessionExportSheet(
            sessionId = id,
            sessionTitle = state.sessions.firstOrNull { it.id == id }?.title ?: "Conversation",
            isRunning = state.isProcessing && state.currentSessionId == id,
            loadSnapshot = viewModel::loadSessionExport,
            onDismiss = { exportSessionId = null }
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val drawerWidth = (maxWidth * .9f).coerceAtMost(360.dp)
        ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(Modifier.width(drawerWidth)) {
                // Closed history does not rebuild while tokens arrive. Search/sort survive reopening.
                if (drawer.isOpen || drawer.targetValue == DrawerValue.Open) historyState.SaveableStateProvider("history") {
                    ChatHistoryDrawer(state.sessions, state.currentSessionId, viewModel::newSession, viewModel::loadSession,
                        viewModel::togglePinSession, viewModel::renameSession, viewModel::deleteSession, viewModel::deleteAllSessions,
                        viewModel::deleteSelectedSessions, { scope.launch { drawer.close() } },
                        isOpen = drawer.targetValue == DrawerValue.Open, isProcessing = state.isProcessing,
                        metadata = state.historyMetadata,
                        onRefreshMetadata = viewModel::refreshHistoryMetadata,
                        onSetTopic = viewModel::setHistoryTopic,
                        onSettings = { scope.launch { drawer.close(); onNavigateToSettings() } },
                        onBrowser = { scope.launch { drawer.close(); onOpenBrowser() } },
                        onExportSession = { id -> scope.launch { drawer.close(); exportSessionId = id } })
                }
            }
        }) {
            ChatConversation(state = state, agentStatusLabelFlow = viewModel.agentStatusLabel, mentionLoader = viewModel::loadMentionCandidates, onInputChanged = viewModel::onInputChanged, onSend = viewModel::sendMessage,
                onStop = { viewModel.cancelCurrentRun() }, onModeSelected = viewModel::setMode,
                onOpenConversations = { scope.launch { drawer.open() } }, onNewConversation = viewModel::newSession,
                onChooseScope = { directoryPicker.launch(null) },
                pendingChanges = pendingChanges, onReviewChanges = {
                    reviewInitialTab = if (pendingChanges.isNotEmpty()) ReviewTab.PENDING else ReviewTab.ACTIVITY
                    showReview = true
                },
                onKeepAllChanges = { viewModel.keepAllChanges() }, onRevertAllChanges = { viewModel.revertAllChanges() },
                onBrowser = onOpenBrowser,
                onExportConversation = { state.currentSessionId?.let { exportSessionId = it } },
                onAttach = { attachments.launch(arrayOf("*/*")) }, onRemoveAttachment = viewModel::removeAttachment,
                onChoosePhoto = {
                    photoPickerSession = sessionKey
                    try {
                        photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: android.content.ActivityNotFoundException) {
                        photoPickerSession = null
                        android.widget.Toast.makeText(context, "No photo picker available.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                onReply = viewModel::setReplyingTo, onDismissReply = viewModel::clearReplyingTo,
                onEditLastUser = viewModel::editLastUserMessage, onRegenerateLast = viewModel::regenerateLastResponse,
                onUpdateChatSettings = viewModel::updateChatSettings, onClearError = viewModel::clearError,
                onModeDecision = { id, approval ->
                    if (approval == null) viewModel.denyExecutionMode(id) else viewModel.acceptExecutionMode(id, approval)
                },
                recoveryTasks = state.recoveryTasks,
                recoveryLoading = state.recoveryLoading,
                recoveryError = state.recoveryError,
                onResumeTask = { taskId, instruction -> viewModel.resumePersistentTask(taskId, instruction) },
                onReconcileTask = viewModel::reconcileTaskInvocation,
                onDismissRecoveryTask = viewModel::dismissTaskRecovery,
                onCancelTask = viewModel::cancelPersistentTask,
                onResumeTeam = viewModel::resumePersistentTeam, onCancelTeam = viewModel::cancelPersistentTeam,
                onReconcileTeam = viewModel::reconcileTeamOperation, onRefreshTeams = viewModel::refreshTaskRecovery,
                onReviewTeamIntervention = viewModel::reviewTeamIntervention)
        }
    }
}

/** Pure presentation: usable in narrow-window and IME regression tests without running an agent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatConversation(
    state: ChatUiState,
    onInputChanged: (String) -> Unit = {}, onSend: () -> Unit = {}, onStop: () -> Unit = {},
    onModeSelected: (OmniMode) -> Unit = {}, onOpenConversations: () -> Unit = {}, onNewConversation: () -> Unit = {},
    onExportConversation: () -> Unit = {},
    onChooseScope: () -> Unit = {}, onBrowser: () -> Unit = {},
    pendingChanges: List<TrackedChange> = emptyList(), onReviewChanges: () -> Unit = {},
    onKeepAllChanges: () -> Unit = {}, onRevertAllChanges: () -> Unit = {},
    onAttach: () -> Unit = {}, onRemoveAttachment: (android.net.Uri) -> Unit = {},
    onReply: (ChatMessage) -> Unit = {}, onDismissReply: () -> Unit = {}, onUpdateChatSettings: (ChatSettings) -> Unit = {},
    onEditLastUser: (String, String) -> Unit = { _, _ -> }, onRegenerateLast: (String) -> Unit = {},
    mentionLoader: suspend () -> List<com.omnidev.workspace.domain.engine.MentionCandidate> = { emptyList() },
    onClearError: () -> Unit = {}, onModeDecision: (String, ModeSwitchPermissionStore.Approval?) -> Unit = { _, _ -> },
    recoveryTasks: List<com.omnidev.workspace.domain.taskstate.TaskRecoverySummary> = emptyList(),
    recoveryLoading: Boolean = false,
    recoveryError: String? = null,
    onResumeTask: (String, String?) -> Unit = { _, _ -> },
    onReconcileTask: (String, String, com.omnidev.workspace.domain.taskstate.InvocationStatus, String) -> Unit = { _, _, _, _ -> },
    onDismissRecoveryTask: (String) -> Unit = {},
    onCancelTask: (String) -> Unit = {},
    onResumeTeam: (String) -> Unit = {}, onCancelTeam: (String) -> Unit = {},
    onReconcileTeam: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onRefreshTeams: () -> Unit = {},
    onReviewTeamIntervention: (String, String) -> Unit = { _, _ -> },
    onChoosePhoto: (() -> Unit)? = null,
    agentStatusLabelFlow: StateFlow<String?>? = null
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    val lastUserId = remember(state.messages) { state.messages.lastOrNull { it.role == MessageRole.USER }?.messageId }
    val title = remember(state.sessions, state.currentSessionId) {
        state.sessions.firstOrNull { it.id == state.currentSessionId }?.title?.ifBlank { "Omni" } ?: "Omni"
    }
    val runStatus = SessionRunStatus.label(
        state.sessions.firstOrNull { it.id == state.currentSessionId }?.runStatus.orEmpty(),
        runInProgress = state.isProcessing
    ).orEmpty()
    val follow = rememberTailFollowState(list, state.currentSessionId,
        Triple(state.messages.size, state.streamingContent, state.consoleEntries.size), forceFollowKey = lastUserId)
    val mediaLayout = remember(state.messages, state.messageConsoleEntries, state.isProcessing) {
        MediaConversationLayout.from(state.messages, state.messageConsoleEntries.keys, state.isProcessing)
    }
    val runningConsole = remember(state.consoleEntries) {
        AgentConsoleSerializer.compact(state.consoleEntries.map(ConsoleRedactor::entry))
    }
    fun leaveEditor(action: () -> Unit) { focusManager.clearFocus(); keyboard?.hide(); action() }
    // Scaffold owns system and IME insets once; the body consumes its padding.
    Scaffold(modifier = Modifier.testTag("chat-conversation"), containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing, topBar = {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().testTag("conversation-header")) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 64.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OmniIconButton(onClick = { leaveEditor(onOpenConversations) }) { Icon(Icons.Default.Menu, "Open conversations") }
                Box(Modifier.weight(1f)) {
                    ModeSelector(state.activeMode, onModeSelected, isProcessing = state.isProcessing, conversationTitle = title,
                        conversationStatus = runStatus)
                }
                OmniIconButton(onClick = { leaveEditor(onExportConversation) }, enabled = state.currentSessionId != null) {
                    Icon(Icons.Default.Share, "Export or share conversation")
                }
                OmniIconButton(onClick = { leaveEditor(onNewConversation) }) { Icon(Icons.Default.Edit, "New conversation") }
            }
        }
    }) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
            val compactComposer = maxHeight < 280.dp
            ChatCompanionHost(state.currentSessionId, state.isProcessing, visible = !compactComposer, modifier = Modifier.fillMaxSize(), activity = companionActivity(state)) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(Modifier.fillMaxSize().companionViewport().testTag("conversation-messages"), state = list,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                            conversationItems(state, mediaLayout, runningConsole,
                                agentStatusLabelFlow = agentStatusLabelFlow,
                                onSuggestion = { prompt -> onInputChanged(prompt); focusRequester.requestFocus(); keyboard?.show() },
                                onReply = { onReply(it); focusRequester.requestFocus(); keyboard?.show() },
                                onEditLastUser = onEditLastUser, onRegenerateLast = onRegenerateLast,
                                onClearError = onClearError, onModeDecision = onModeDecision, onBrowser = onBrowser,
                                leadingContent = {
                                    TeamRecoverySection(state.recoveryTeams, !state.isProcessing, onResumeTeam, onCancelTeam, onReconcileTeam, onRefreshTeams, onReviewTeamIntervention,
                                        allowResume = com.omnidev.workspace.BuildConfig.ALLOW_TEAM)
                                    TaskRecoverySection(tasks = recoveryTasks, loading = recoveryLoading, error = recoveryError,
                                        actionsEnabled = !state.isProcessing, onResume = onResumeTask,
                                        additionalInstruction = state.inputText, onReconcile = onReconcileTask,
                                        onDismiss = onDismissRecoveryTask, onCancel = onCancelTask)
                                })
                        }
                        OmniAnimatedVisibility(!follow.following, Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
                            SmallFloatingActionButton(onClick = { follow.resume() }, containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                                Icon(Icons.Default.KeyboardArrowDown, "Jump to latest message")
                            }
                        }
                    }
                    PendingChangesPill(pendingChanges, state.isProcessing, onReviewChanges, onKeepAllChanges, onRevertAllChanges)
                    ChatInputBar(state.inputText, onInputChanged, onSend, onStop, state.isProcessing, state.pendingAttachments, onAttach,
                        onRemoveAttachment, state.replyingTo, onDismissReply, state.chatSettings, onUpdateChatSettings, focusRequester,
                        scopeLabel = if ((state.activeMode == OmniMode.CHAT && com.omnidev.workspace.BuildConfig.ALLOW_AGENT) || state.isGodModeEnabled) null
                            else state.targetContextDisplayName ?: state.targetContext?.substringAfterLast('/')?.ifBlank { state.targetContext },
                        onChooseScope = onChooseScope, compact = compactComposer,
                        showScopeChooser = (state.activeMode != OmniMode.CHAT || !com.omnidev.workspace.BuildConfig.ALLOW_AGENT) && !state.isGodModeEnabled,
                        allowSteering = state.canSteer, submittedRevision = state.submittedSteeringRevision,
                        appliedRevision = state.appliedSteeringRevision, mentionLoader = mentionLoader, onChoosePhoto = onChoosePhoto)
                }
            }
        }
    }
}

@Composable
internal fun ChatErrorBanner(
    error: String,
    onDismiss: () -> Unit,
    language: ConversationLanguage = ConversationLanguage.ENGLISH,
) {
    val sentence = remember(error, language) { RuntimeCopy.errorSummary(error, language) }
    val diagnostics = AgentConsoleVisibility.visible()
    var details by rememberSaveable(error) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column {
            Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(sentence, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    // The raw message is a development detail, not something to hand a person.
                    if (diagnostics) TextButton(onClick = { details = !details }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text(if (details) "Hide details" else "Details")
                    }
                }
                OmniIconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Dismiss error") }
            }
            // Inline details also work inside the native assistant's existing window.
            if (diagnostics && details) SelectionContainer {
                Text(error, Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModeSwitchRequestCard(
    request: com.omnidev.workspace.data.model.ExecutionModeRequest,
    enabled: Boolean,
    onOnce: () -> Unit,
    onAlwaysTransition: () -> Unit,
    onAllSession: () -> Unit,
    onDeny: () -> Unit
) {
    val pending = request.status == "pending"
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val source = request.sourceMode ?: "current mode"
            val target = if (request.mode == "SWARM") "Multi-agent" else request.mode.lowercase().replaceFirstChar { it.uppercase() }
            Text(
                text = if (pending) "$source → $target" else "Mode decision: ${request.status.replace('_', ' ')}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            request.confidence?.let {
                Text(
                    text = "Local confidence: ${(it * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                )
            }
            if (pending) {
                Text("Allow Omni to change execution mode for this task.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = onOnce, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow once")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = onAlwaysTransition, enabled = enabled) { Text("Always this switch") }
                    OutlinedButton(onClick = onAllSession, enabled = enabled) { Text("All this session") }
                    TextButton(onClick = onDeny, enabled = enabled) { Text("Deny") }
                }
            }
        }
    }
}
