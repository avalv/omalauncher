package dev.omalauncher.ui.settings

import android.net.ConnectivityManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.hearing.LanguageId
import dev.omalauncher.hearing.LocalModel
import dev.omalauncher.voice.ModelFiles
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

@Composable
fun HearingScreen(onDismiss: () -> Unit) {
    OverlayPanel(stringResource(R.string.hearing_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(stringResource(R.string.hearing_about), Modifier.padding(vertical = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            ModelRow(LocalModel.PARAKEET.name, LocalModel.PARAKEET.files, R.string.hearing_parakeet)
            ModelRow(LocalModel.SENSE_VOICE.name, LocalModel.SENSE_VOICE.files, R.string.hearing_sensevoice)
            ModelRow(LanguageId.NAME, LanguageId.files, R.string.hearing_language_id)
        }
    }
}

@Composable
private fun ModelRow(
    name: String,
    files: ModelFiles,
    @StringRes about: Int,
) {
    val context = LocalContext.current
    val downloaded = remember(files.changes) { files.downloaded(context) }
    val size = files.size(context, files.size)
    Column(Modifier.card(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(name, style = Mono.copy(fontSize = TextSize.Item))
        BasicText(stringResource(about, size), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        when {
            downloaded -> BracketAction(stringResource(R.string.hearing_delete, size), Palette.muted) { files.delete(context) }
            files.downloading -> {
                val fraction = (files.done.toFloat() / files.size).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(LauncherStyle.shape(2.dp)).background(Palette.muted.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Palette.accent))
                }
                val progress = if (files.checking) stringResource(R.string.voice_parakeet_checking) else stringResource(R.string.voice_parakeet_progress, files.size(context, files.done), size)
                BasicText(progress, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                BracketAction(stringResource(R.string.voice_parakeet_cancel), Palette.muted) { files.cancel() }
            }
            else -> {
                files.error?.let { BasicText(stringResource(R.string.voice_parakeet_failed, it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }
                val metered = remember { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }
                if (metered) BasicText(stringResource(R.string.voice_parakeet_mobile_data), style = Mono.copy(color = Palette.named("yellow") ?: Palette.accent, fontSize = TextSize.Small))
                BracketAction(stringResource(R.string.voice_parakeet_download), Palette.accent) { files.download(context) }
            }
        }
    }
}
