package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.JobState
import dev.omalauncher.widgets.AgentPrompt
import dev.omalauncher.widgets.AgentPrompts
import dev.omalauncher.widgets.PromptStatus
import dev.omalauncher.widgets.compareAgentPromptCommand
import dev.omalauncher.widgets.editAgentPromptCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys

@Composable
fun AgentsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onOpen: (Agent) -> Unit,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    val store = runtime.agents
    val scope = rememberCoroutineScope()
    OverlayPanel(stringResource(R.string.agents_title), onDismiss, contentWidth = ReadingWidth) {
        BasicText(
            stringResource(R.string.agents_intro),
            Modifier.padding(vertical = 8.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AGENTS, key = { it.bin }) { agent ->
                AgentRow(
                    agent = agent,
                    installed = agent in store.installed,
                    state = store.states[agent.bin] ?: JobState.Idle,
                    onInstall = { scope.launch { store.install(agent) } },
                    onRemove = { scope.launch { store.remove(agent) } },
                    onOpen = { onOpen(agent) },
                )
            }
            prompts(runtime, onAgent)
        }
    }
}

@Composable
private fun AgentRow(
    agent: Agent,
    installed: Boolean,
    state: JobState,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    Column(
        Modifier.card(10.dp),
    ) {
        ActionsRow(
            actions = {
                when {
                    state is JobState.Working -> BasicText("${stringResource(state.action)}…", style = Mono.copy(color = Palette.accent))
                    installed -> {
                        BracketAction(stringResource(R.string.agents_open), Palette.green, Modifier.takesPassedKeys(), onOpen)
                        BracketAction(stringResource(R.string.agents_remove), Palette.red, Modifier.passesKeys(), onRemove)
                    }
                    else -> BracketAction(stringResource(R.string.agents_install), Palette.accent, Modifier.takesPassedKeys().passesKeys(), onInstall)
                }
            },
        ) {
            Column {
                BasicText(agent.name, style = Mono.copy(fontSize = TextSize.Item))
                BasicText(stringResource(agent.description), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        JobLog(state)
    }
}

private fun LazyListScope.prompts(
    runtime: Runtime,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    item(key = "prompts") {
        val dir = runtime.widgets.promptsDir
        val scope = rememberCoroutineScope()
        var changes by remember { mutableIntStateOf(0) }
        val statuses by produceState(emptyMap<AgentPrompt, PromptStatus>(), changes) {
            while (true) {
                value = withContext(Dispatchers.IO) { AgentPrompt.entries.associateWith { AgentPrompts.status(dir, it, runtime.provisioner::recorded) } }
                delay(2_000)
            }
        }

        fun reset(prompts: List<AgentPrompt>) {
            scope.launch {
                withContext(Dispatchers.IO) { prompts.forEach { runCatching { AgentPrompts.reset(dir, it, runtime.provisioner::adopt) } } }
                changes++
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(stringResource(R.string.prompts_title), Modifier.padding(top = 20.dp), style = Mono.copy(color = Palette.accent))
            BasicText(
                stringResource(R.string.prompts_intro, "~/${AgentPrompts.GUEST_DIR}"),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            for (prompt in AgentPrompt.entries) {
                val status = statuses[prompt] ?: PromptStatus.Stock
                PromptRow(
                    prompt,
                    status,
                    onEdit = { onAgent("Edit prompt ${prompt.fileName}") { editAgentPromptCommand(it, prompt) } },
                    onCompare = { onAgent("Compare prompt ${prompt.fileName}") { compareAgentPromptCommand(it, prompt) } },
                    onReset = { reset(listOf(prompt)) },
                )
            }
            if (statuses.values.any { it != PromptStatus.Stock }) {
                ActionsRow(Modifier.fillMaxWidth(), actions = {
                    BracketAction(stringResource(R.string.prompts_reset_all), Palette.red) { reset(AgentPrompt.entries) }
                }) {}
            }
        }
    }
}

@Composable
private fun PromptRow(
    prompt: AgentPrompt,
    status: PromptStatus,
    onEdit: () -> Unit,
    onCompare: () -> Unit,
    onReset: () -> Unit,
) {
    ActionsRow(
        Modifier.card(10.dp),
        actions = {
            BracketAction(stringResource(R.string.prompts_edit), Palette.accent, onClick = onEdit)
            if (status == PromptStatus.AuthorNewer) BracketAction(stringResource(R.string.prompts_compare), Palette.green, onClick = onCompare)
            if (status != PromptStatus.Stock) BracketAction(stringResource(R.string.prompts_reset), Palette.red, onClick = onReset)
        },
    ) {
        Column {
            BasicText(stringResource(prompt.label), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(
                    when (status) {
                        PromptStatus.Stock -> R.string.prompts_as_authors
                        PromptStatus.Edited -> R.string.prompts_edited
                        PromptStatus.AuthorNewer -> R.string.prompts_author_newer
                    },
                ),
                style = Mono.copy(color = if (status == PromptStatus.AuthorNewer) Palette.accent else Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
}
