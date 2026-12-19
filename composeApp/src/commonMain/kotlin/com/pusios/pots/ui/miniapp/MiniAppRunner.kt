package com.pusios.pots.ui.miniapp

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pusios.pots.PlatformBackHandler
import com.pusios.pots.data.miniapp.MiniApp
import com.pusios.pots.data.miniapp.MiniAppAutomation
import com.pusios.pots.data.miniapp.MiniAppKind
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.miniapp.MiniAppServer
import com.pusios.pots.data.miniapp.MiniAppVersion
import com.pusios.pots.openUrl
import com.pusios.pots.saveFileToDevice
import com.pusios.pots.ui.dynamicui.LocalMiniAppRuntime
import com.pusios.pots.ui.dynamicui.PotsUiParser
import com.pusios.pots.ui.dynamicui.PotsUiRenderer
import com.pusios.pots.ui.handCursor
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.mini_app_agent_needed
import pots.composeapp.generated.resources.mini_app_automations
import pots.composeapp.generated.resources.mini_app_cancel
import pots.composeapp.generated.resources.mini_app_delete_confirm
import pots.composeapp.generated.resources.mini_app_delete_message
import pots.composeapp.generated.resources.mini_app_delete_title
import pots.composeapp.generated.resources.mini_app_export_base
import pots.composeapp.generated.resources.mini_app_export_failed
import pots.composeapp.generated.resources.mini_app_needs_local_action
import pots.composeapp.generated.resources.mini_app_no_screens
import pots.composeapp.generated.resources.mini_app_open_editor
import pots.composeapp.generated.resources.mini_app_restore
import pots.composeapp.generated.resources.mini_app_run_automation
import pots.composeapp.generated.resources.mini_app_runner_server_unavailable
import pots.composeapp.generated.resources.mini_app_send_to_agent
import pots.composeapp.generated.resources.mini_app_version_entry
import pots.composeapp.generated.resources.mini_app_versions

/**
 * A saved app, running on its own.
 *
 * It opens the newest saved version — the same manifest the menu lists — and
 * runs without the model: local `store_put` / `store_delete` / `navigate` /
 * `host_call` actions write to the app's SQLite store and survive a restart.
 * What cannot work offline (an agent callback, an automation, a declared `llm`
 * capability) is stated plainly with a way into the editor; nothing is sent to
 * the agent behind the user's back.
 */
@Composable
fun MiniAppRunnerScreen(
    appId: String,
    onExit: () -> Unit,
    onEdit: (String) -> Unit,
    onRunAutomation: (appId: String, automationId: String) -> Unit,
    onRunAgent: (appId: String, prompt: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val repository: MiniAppRepository = koinInject()
    val server: MiniAppServer = koinInject()
    val isPreview = LocalInspectionMode.current
    val apps by repository.apps.collectAsStateWithLifecycle()
    // The menu launches the last saved version, never an unsaved draft.
    val app = remember(apps, appId) { repository.launchTarget(appId) }

    var currentScreenId by rememberSaveable(appId) { mutableStateOf(app?.latestScreen?.id) }
    val backStack = remember(appId) { MiniAppBackStack() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val latestApp by rememberUpdatedState(app)

    val navigateTo: (String) -> Unit = { target ->
        val current = latestApp
        val index = current?.screens?.indexOfFirst { it.id == target || it.title == target } ?: -1
        if (current != null && index >= 0) {
            currentScreenId?.let(backStack::push)
            currentScreenId = current.screens[index].id
        }
    }
    val session = remember(appId) {
        MiniAppSession(appId = appId, repository = repository, onNavigate = navigateTo)
    }
    // Leaving the app must end its work: no host call or scope survives it.
    DisposableEffect(session) {
        onDispose { session.close() }
    }

    val goBack: () -> Unit = {
        val previous = backStack.pop()
        if (previous != null) currentScreenId = previous else onExit()
    }
    PlatformBackHandler(enabled = true) { goBack() }

    // A web app is a folder served over loopback; opening it is the whole
    // launch flow. Native apps continue into the runner below.
    LaunchedEffect(app?.id, app?.kind, app?.entryPoint) {
        val current = app ?: return@LaunchedEffect
        val entry = current.entryPoint
        if (!isPreview && current.kind == MiniAppKind.WEB && !entry.isNullOrBlank()) {
            server.start()
            if (server.state.value.running) {
                openUrl("${server.state.value.url}/apps/${current.id}/$entry")
                onExit()
            }
        }
    }

    LaunchedEffect(app?.id, app?.updatedAt) {
        val screens = app?.screens.orEmpty()
        if (screens.isNotEmpty() && screens.none { it.id == currentScreenId }) {
            currentScreenId = screens.last().id
        }
    }

    if (app == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.mini_app_no_screens))
        }
        return
    }

    val screen = app.screens.firstOrNull { it.id == currentScreenId } ?: app.latestScreen
    val needs = remember(app) { agentNeeds(app) }
    var showVersions by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingAgent by remember { mutableStateOf<String?>(null) }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            MiniAppTopBar(
                title = app.name,
                icon = app.icon,
                subtitle = app.description,
                canGoBack = !backStack.isAtRoot,
                onBack = goBack,
                onExit = onExit,
                onEdit = { onEdit(app.id) },
                onReload = {
                    repository.reload()
                    backStack.clear()
                    currentScreenId = repository.launchTarget(app.id)?.latestScreen?.id
                },
                onHistory = { showVersions = true },
                onExport = {
                    scope.launch {
                        val json = repository.export(app.id)
                        if (json == null) {
                            snackbar.showSnackbar(getString(Res.string.mini_app_export_failed))
                        } else {
                            saveFileToDevice(
                                bytes = json.encodeToByteArray(),
                                baseName = "${getString(Res.string.mini_app_export_base)}-${app.name}",
                                extension = "json",
                            )
                        }
                    }
                },
                onDelete = { confirmDelete = true },
            )

            if (needs.isNotEmpty()) {
                AgentNeededBanner(needs = needs, onOpenEditor = { onEdit(app.id) })
            }

            if (app.screens.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    app.screens.forEachIndexed { index, item ->
                        val selected = item.id == screen?.id
                        Surface(
                            modifier = Modifier.clip(RoundedCornerShape(50)).handCursor(),
                            shape = RoundedCornerShape(50),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            },
                            onClick = {
                                if (!selected) {
                                    screen?.id?.let(backStack::push)
                                    currentScreenId = item.id
                                }
                            },
                        ) {
                            Text(
                                text = item.title.ifBlank { "Screen ${index + 1}" },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (app.kind == MiniAppKind.WEB && !server.state.value.running) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(Res.string.mini_app_runner_server_unavailable), modifier = Modifier.padding(16.dp))
                    }
                } else if (screen == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(Res.string.mini_app_no_screens))
                    }
                } else {
                    val node = remember(screen.potsUiJson) {
                        (PotsUiParser.parseUiBlockBody(screen.potsUiJson) as? PotsUiParser.UiBlockResult.Ui)?.node
                    }
                    CompositionLocalProvider(LocalMiniAppRuntime provides session) {
                        if (node == null) {
                            Text(screen.potsUiJson, modifier = Modifier.padding(16.dp))
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PotsUiRenderer(
                                    node = node,
                                    isInteractive = true,
                                    onCallback = { event, data ->
                                        // A callback is exactly the part that needs the model.
                                        // Show the state and let the user choose; never fire the
                                        // request from here.
                                        pendingAgent = "The user pressed \"$event\" in the mini-app \"${app.name}\"" +
                                            if (data.isNotEmpty()) " with: $data." else "."
                                    },
                                    wrapInCard = false,
                                )
                                if (app.automations.isNotEmpty()) {
                                    AutomationsCard(
                                        app = app,
                                        onRun = { automation -> onRunAutomation(app.id, automation.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            SnackbarHost(hostState = snackbar, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }

    pendingAgent?.let { prompt ->
        AlertDialog(
            onDismissRequest = { pendingAgent = null },
            title = { Text(stringResource(Res.string.mini_app_agent_needed)) },
            text = { Text(stringResource(Res.string.mini_app_needs_local_action)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingAgent = null
                        onEdit(app.id)
                    },
                ) { Text(stringResource(Res.string.mini_app_open_editor)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingAgent = null
                        onRunAgent(app.id, prompt)
                    },
                ) { Text(stringResource(Res.string.mini_app_send_to_agent)) }
            },
        )
    }

    if (showVersions) {
        VersionsDialog(
            versions = repository.versions(app.id),
            onDismiss = { showVersions = false },
            onRestore = { version ->
                repository.restoreVersion(app.id, version)
                backStack.clear()
                currentScreenId = repository.launchTarget(app.id)?.latestScreen?.id
                showVersions = false
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(Res.string.mini_app_delete_title)) },
            text = { Text(stringResource(Res.string.mini_app_delete_message, app.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            repository.delete(app.id)
                            onExit()
                        }
                    },
                ) { Text(stringResource(Res.string.mini_app_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(Res.string.mini_app_cancel)) }
            },
        )
    }
}

/** Says what cannot run offline and offers the only honest way forward. */
@Composable
private fun AgentNeededBanner(
    needs: List<MiniAppAgentNeed>,
    onOpenEditor: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.mini_app_agent_needed),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                needs.take(2).forEach { need ->
                    Text(
                        text = need.screen?.let { "$it — ${need.reason}" } ?: need.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(onClick = onOpenEditor, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.mini_app_open_editor))
            }
        }
    }
}

@Composable
private fun VersionsDialog(
    versions: List<MiniAppVersion>,
    onDismiss: () -> Unit,
    onRestore: (Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.mini_app_versions)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                versions.forEach { version ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(Res.string.mini_app_version_entry, version.version, version.message),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { onRestore(version.version) }) {
                            Text(stringResource(Res.string.mini_app_restore))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.mini_app_cancel)) }
        },
    )
}

@Composable
private fun AutomationsCard(
    app: MiniApp,
    onRun: (MiniAppAutomation) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(Res.string.mini_app_automations), style = MaterialTheme.typography.titleSmall)
            app.automations.forEach { automation ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = automation.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        automation.cron?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = { onRun(automation) }, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(Res.string.mini_app_run_automation))
                    }
                }
            }
        }
    }
}
