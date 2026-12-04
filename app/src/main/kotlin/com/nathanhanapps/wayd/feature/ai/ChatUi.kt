package com.nathanhanapps.wayd.feature.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nathanhanapps.wayd.R
import com.nathanhanapps.wayd.ai.ChatOutcome
import com.nathanhanapps.wayd.ai.MediaKind
import kotlinx.coroutines.delay

/**
 * Insights chat. Answers cite the window's report rows; attachments are the user's own media, kept in memory for this chat and sent
 * only to the selected provider (external sends always show the preview first).
 *
 * [compact]: a slim panel meant to be pinned above a scrolling page with a bounded height ([modifier] carries the cap). The messages
 * scroll inside it and the one-row input stays visible, so the user can read the page and ask at the same time. Otherwise it is the
 * full AI card used inside a scrolling list.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun InsightsChatCard(
    window: String,
    scope: ChatScope? = null,
    title: String = stringResource(R.string.chat_title),
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    vm: InsightsChatViewModel = hiltViewModel(),
) {
    val messages by vm.messages.collectAsStateWithLifecycle()
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var micDenied by remember { mutableStateOf(false) }

    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { if (it.isNotEmpty()) vm.attachImages(it) }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::attachVideo) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::attachAudio) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micDenied = !granted; if (granted) vm.startVoice() }

    fun send(q: String) { vm.send(window, q, scope); text = "" }

    val shown = messages.filter { it.window == (scope?.key ?: window) }
    val scheme = MaterialTheme.colorScheme
    val input = ChatInputActions(
        onAttachPhoto = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onAttachVideo = { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
        onAttachAudio = { pickAudio.launch(arrayOf("audio/*")) },
        onMic = {
            when {
                recording -> vm.stopVoice()
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> vm.startVoice()
                else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onSend = { send(text) },
        onCancel = vm::cancel,
    )
    val hints = stringArrayResource(if (scope != null) R.array.chat_hints_app else R.array.chat_hints).toList()
    val canSend = !busy && (text.isNotBlank() || attachments.any { it.kind == MediaKind.AUDIO } || recording)

    // Status lines and pending attachments, shared by both layouts.
    val extras: @Composable ColumnScope.() -> Unit = {
        if (busy) {
            val phase by vm.phase.collectAsStateWithLifecycle()
            PhaseNotice(phase)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        notice?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = scheme.error) }
        if (micDenied) Text(stringResource(R.string.chat_mic_denied), style = MaterialTheme.typography.bodySmall, color = scheme.error)
        if (attachments.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            attachments.forEach { a ->
                InputChip(selected = false, onClick = { vm.remove(a.key) }, label = { Text(a.title, maxLines = 1) },
                    trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.chat_remove), Modifier.size(16.dp)) })
            }
        }
        if (attachments.any { it.kind == MediaKind.IMAGE && it.media.size > 1 }) Text(stringResource(R.string.chat_video_note), style = MaterialTheme.typography.labelSmall)
    }

    if (compact) {
        val scroll = rememberScrollState()
        // Keep the newest exchange in view as questions are sent and answers arrive.
        LaunchedEffect(shown.size, shown.lastOrNull()?.outcome, busy) { withFrameNanos { }; scroll.animateScrollTo(scroll.maxValue) }
        Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = scheme.surfaceContainer, contentColor = scheme.onSurface) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiMark(size = 18.dp)
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    com.nathanhanapps.wayd.feature.common.HelpHint(stringResource(R.string.chat_help))
                    if (shown.isNotEmpty() && !busy) TextButton(onClick = vm::clear, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                        Text(stringResource(R.string.chat_clear), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (shown.isNotEmpty()) Column(
                    Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    shown.forEach { m -> ChatExchange(m, busy && m.outcome == null, compact = true) { q -> send(q) } }
                }
                Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = extras)
                ChatInput(text, { text = it.take(500) }, hints, busy, recording, canSend, compact = true, input)
            }
        }
    } else {
        AiAssistCard(
            title, modifier,
            help = stringResource(R.string.chat_help),
            action = if (shown.isNotEmpty() && !busy) ({ TextButton(onClick = vm::clear) { Text(stringResource(R.string.chat_clear)) } }) else null,
        ) {
            shown.forEach { m -> ChatExchange(m, busy && m.outcome == null, compact = false) { q -> send(q) } }
            extras()
            ChatInput(text, { text = it.take(500) }, hints, busy, recording, canSend, compact = false, input)
        }
    }
}

private class ChatInputActions(
    val onAttachPhoto: () -> Unit,
    val onAttachVideo: () -> Unit,
    val onAttachAudio: () -> Unit,
    val onMic: () -> Unit,
    val onSend: () -> Unit,
    val onCancel: () -> Unit,
)

/** Rounded input: one row (attach, text, mic, send) when [compact], otherwise text above a tool row. */
@Composable
private fun ChatInput(
    text: String, onText: (String) -> Unit, hints: List<String>, busy: Boolean, recording: Boolean, canSend: Boolean, compact: Boolean, a: ChatInputActions,
) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val field: @Composable (Modifier) -> Unit = { m ->
        Box(m.heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                text, onText, Modifier.fillMaxWidth(), enabled = !busy, maxLines = if (compact) 4 else 6,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), cursorBrush = SolidColor(scheme.primary),
            )
            if (text.isEmpty()) RotatingHint(if (recording) listOf(stringResource(R.string.chat_recording)) else hints, recording)
        }
    }
    val attach: @Composable () -> Unit = {
        Box {
            IconButton(onClick = { menu = true }, enabled = !busy) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.chat_attach)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_attach_photo)) }, onClick = { menu = false; a.onAttachPhoto() })
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_attach_video)) }, onClick = { menu = false; a.onAttachVideo() })
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_attach_audio)) }, onClick = { menu = false; a.onAttachAudio() })
            }
        }
    }
    val trailing: @Composable () -> Unit = {
        IconButton(onClick = a.onMic, enabled = !busy) {
            Icon(MicIcon, contentDescription = stringResource(if (recording) R.string.chat_voice_stop else R.string.chat_voice_start),
                tint = if (recording) scheme.error else scheme.onSurfaceVariant)
        }
        // A solid round send button in the text colour, as in current chat apps.
        val colors = IconButtonDefaults.filledIconButtonColors(containerColor = scheme.onSurface, contentColor = scheme.surface)
        if (busy) FilledIconButton(onClick = a.onCancel, colors = colors) { Icon(StopIcon, contentDescription = stringResource(R.string.ai_cancel)) }
        else FilledIconButton(onClick = a.onSend, enabled = canSend, colors = colors) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.chat_send), Modifier.size(20.dp))
        }
    }
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(if (compact) 24.dp else 28.dp), color = scheme.surface, contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        if (compact) Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            attach()
            field(Modifier.weight(1f).padding(horizontal = 2.dp, vertical = 8.dp))
            trailing()
        } else Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            field(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                attach()
                Spacer(Modifier.weight(1f))
                trailing()
            }
        }
    }
}

/** Grey example questions that roll upward one after another while the box is empty. */
@Composable
private fun RotatingHint(hints: List<String>, alert: Boolean) {
    var index by remember(hints) { mutableIntStateOf(0) }
    LaunchedEffect(hints) {
        while (hints.size > 1) {
            delay(3200)
            index = (index + 1) % hints.size
        }
    }
    AnimatedContent(
        targetState = hints.getOrElse(index) { "" },
        transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) },
        label = "chatHint",
    ) { hint ->
        Text(
            hint, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
    }
}

/** The question as a right-aligned bubble; the answer as plain text with a small footer (copy, model, time) and follow-ups. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ChatExchange(m: ChatMessage, working: Boolean, compact: Boolean, ask: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val body = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalArrangement = Arrangement.End) {
            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp), color = scheme.surfaceContainerHighest, contentColor = scheme.onSurface) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 10.dp)) {
                    Text(m.question.ifBlank { stringResource(R.string.chat_audio_only) }, style = body)
                    if (m.attachments.isNotEmpty()) Text(m.attachments.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
        val small = MaterialTheme.typography.bodySmall
        when (val o = m.outcome) {
            null -> if (working) Text(stringResource(R.string.ai_running), style = small, color = scheme.onSurfaceVariant)
            is ChatOutcome.Answered -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(o.answer.answer, style = body)
                o.answer.mediaNotes.forEach { Text(stringResource(R.string.chat_media_notes, it), style = small, color = scheme.onSurfaceVariant) }
                if (o.answer.evidence.isNotEmpty()) Text(stringResource(R.string.labels_citations, o.answer.evidence.joinToString(" · ")), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                val clipboard = LocalClipboardManager.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { clipboard.setText(AnnotatedString(o.answer.answer)) }, Modifier.size(32.dp)) {
                        Icon(CopyIcon, contentDescription = stringResource(R.string.chat_copy), Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                    }
                    // The answer is labelled as AI output here, next to the model that wrote it.
                    Text(stringResource(R.string.labels_ai, o.answer.model.removePrefix("ext:").removePrefix("models/")) + " · ${o.answer.durationMs / 1000} s", style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (o.answer.followUps.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    o.answer.followUps.forEach { q -> SuggestionChip(onClick = { ask(q) }, label = { Text(q, maxLines = 2) }) }
                }
            }
            ChatOutcome.NoModel -> Text(stringResource(R.string.ai_no_model), style = small)
            ChatOutcome.Declined -> Text(stringResource(R.string.xg_declined), style = small)
            ChatOutcome.Unreliable -> Text(stringResource(R.string.ai_unreliable), style = small, color = scheme.error)
            is ChatOutcome.MediaUnsupported -> Text(stringResource(R.string.chat_media_unsupported, stringResource(if (o.kind == MediaKind.IMAGE) R.string.chat_kind_image else R.string.chat_kind_audio)), style = small, color = scheme.error)
            is ChatOutcome.Failed -> Text(stringResource(R.string.chat_failed, if (o.code.startsWith("ext_")) externalErrorLabel(o.code) else o.code), style = small, color = scheme.error)
        }
    }
}

/** Rounded square "stop" glyph for cancelling an answer in progress. */
private val StopIcon = ImageVector.Builder("Stop", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(8f, 7f); horizontalLineTo(16f); curveTo(16.55f, 7f, 17f, 7.45f, 17f, 8f); verticalLineTo(16f); curveTo(17f, 16.55f, 16.55f, 17f, 16f, 17f)
        horizontalLineTo(8f); curveTo(7.45f, 17f, 7f, 16.55f, 7f, 16f); verticalLineTo(8f); curveTo(7f, 7.45f, 7.45f, 7f, 8f, 7f); close()
    }
}.build()

/** Two overlapping sheets (the core icon set has no copy glyph). */
private val CopyIcon = ImageVector.Builder("Copy", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(16f, 1f); horizontalLineTo(4f); curveTo(2.9f, 1f, 2f, 1.9f, 2f, 3f); verticalLineTo(17f); horizontalLineTo(4f); verticalLineTo(3f); horizontalLineTo(16f); close()
        moveTo(19f, 5f); horizontalLineTo(8f); curveTo(6.9f, 5f, 6f, 5.9f, 6f, 7f); verticalLineTo(21f); curveTo(6f, 22.1f, 6.9f, 23f, 8f, 23f); horizontalLineTo(19f)
        curveTo(20.1f, 23f, 21f, 22.1f, 21f, 21f); verticalLineTo(7f); curveTo(21f, 5.9f, 20.1f, 5f, 19f, 5f); close()
        moveTo(19f, 21f); horizontalLineTo(8f); verticalLineTo(7f); horizontalLineTo(19f); close()
    }
}.build()

/** Microphone glyph (the core icon set has none); tinted by the caller. */
private val MicIcon = ImageVector.Builder("Mic", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(12f, 14f); curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f); verticalLineTo(5f); curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
        curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f); verticalLineTo(11f); curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f); close()
    }
    path(fill = SolidColor(Color.Black)) {
        moveTo(17f, 11f); curveTo(17f, 13.76f, 14.76f, 16f, 12f, 16f); curveTo(9.24f, 16f, 7f, 13.76f, 7f, 11f); horizontalLineTo(5f)
        curveTo(5f, 14.53f, 7.61f, 17.43f, 11f, 17.92f); verticalLineTo(21f); horizontalLineTo(13f); verticalLineTo(17.92f)
        curveTo(16.39f, 17.43f, 19f, 14.53f, 19f, 11f); close()
    }
}.build()
