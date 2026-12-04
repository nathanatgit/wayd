package com.nathanhanapps.wayd.feature.apps

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import com.nathanhanapps.wayd.R
import com.nathanhanapps.wayd.core.db.ApkFact
import com.nathanhanapps.wayd.core.model.ApkFactKind
import com.nathanhanapps.wayd.feature.analysis.AppIcon
import com.nathanhanapps.wayd.feature.analysis.ItemLabelDetails
import com.nathanhanapps.wayd.feature.analysis.ItemLabelMarkers
import com.nathanhanapps.wayd.feature.analysis.LabelContext
import com.nathanhanapps.wayd.feature.analysis.LabelViewModel
import com.nathanhanapps.wayd.feature.analysis.Windows
import com.nathanhanapps.wayd.feature.common.GroupDivider
import com.nathanhanapps.wayd.feature.common.HelpHint
import com.nathanhanapps.wayd.feature.common.InsetGroup
import com.nathanhanapps.wayd.feature.common.ItemRow
import java.text.DateFormat
import java.util.Date

/**
 * APK scanner: one scrolling page. List mode is a search field over an inset group of scanned apps; detail mode is the app's header
 * (icon, name, package, snapshot time) followed by the static dashboard. Caveats sit behind "?" hints instead of paragraphs.
 */
@Composable
fun ApkScanScreen(onBack: () -> Unit, vm: ApkScanViewModel = hiltViewModel(), labelVm: LabelViewModel = hiltViewModel()) {
    val apps by vm.apps.collectAsStateWithLifecycle()
    val limited by vm.limited.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val labelContext by labelVm.context.collectAsStateWithLifecycle()
    LaunchedEffect(selected) { labelVm.select(selected, Windows.TODAY) }
    val evidence by vm.evidence.collectAsStateWithLifecycle()
    val work by vm.work.collectAsStateWithLifecycle()
    val busy = work?.state?.isFinished == false
    val labels = hiltViewModel<LabelsHolder>().labels
    var query by rememberSaveable { mutableStateOf("") }
    var openKinds by remember(selected) { mutableStateOf(emptySet<ApkFactKind>()) }
    BackHandler(enabled = selected.isNotEmpty()) { vm.select("") }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (selected.isNotEmpty()) vm.select("") else onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Text(stringResource(R.string.apk_title), style = MaterialTheme.typography.titleLarge)
            HelpHint(stringResource(R.string.apk_limits))
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            if (busy) TextButton(onClick = vm::cancel) { Text(stringResource(R.string.apk_cancel)) }
            else FilledTonalButton(onClick = { vm.scan(selected.ifEmpty { null }) }) {
                Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                Text(stringResource(if (selected.isEmpty()) R.string.apk_scan_all else R.string.apk_rescan), Modifier.padding(start = 6.dp))
            }
        }
        // Scan status: a progress bar while running, one quiet line when finished.
        work?.let { info ->
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (busy) {
                    val done = info.progress.getInt("done", 0)
                    val total = info.progress.getInt("total", 0)
                    if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val status = when {
                    busy -> stringResource(R.string.apk_progress, info.progress.getInt("done", 0), info.progress.getInt("total", 0), info.progress.getInt("failed", 0))
                    info.state == WorkInfo.State.SUCCEEDED -> stringResource(R.string.apk_finished,
                        info.outputData.getInt("scanned", 0), info.outputData.getInt("cached", 0), info.outputData.getInt("failed", 0), info.outputData.getLong("seconds", 0))
                    info.state == WorkInfo.State.CANCELLED -> stringResource(R.string.apk_cancelled)
                    else -> stringResource(R.string.apk_failed)
                }
                Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selected.isEmpty()) {
                item(key = "search") {
                    OutlinedTextField(
                        query, { query = it.take(255) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp),
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        placeholder = { Text(stringResource(R.string.apk_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
                if (query.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))) item(key = "scan-pkg") {
                    TextButton(onClick = { vm.select(query); vm.scan(query) }, enabled = !busy) { Text(stringResource(R.string.apk_scan_package, query)) }
                }
                val shown = apps.filter { query.isBlank() || it.pkg.contains(query, true) || it.label.contains(query, true) || it.signerSubject?.contains(query, true) == true }
                item(key = "apps") {
                    InsetGroup(stringResource(R.string.apk_results, shown.size)) {
                        shown.forEachIndexed { i, app ->
                            if (i > 0) GroupDivider()
                            val kind = stringResource(if (app.isSystem) R.string.apk_system else R.string.apk_user)
                            ItemRow(
                                app.label, app.pkg,
                                caption = listOfNotNull(kind, if (app.pkg in limited) stringResource(R.string.apk_partial) else null, app.signerSubject).joinToString(" · "),
                                leading = { AppIcon(labels, app.pkg, 36) },
                                onClick = { vm.select(app.pkg) },
                                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline) },
                            )
                        }
                    }
                }
            } else {
                val e = evidence
                item(key = "app-header") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        AppIcon(labels, selected, 48)
                        Column(Modifier.weight(1f)) {
                            Text(e?.app?.label ?: selected, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(selected, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            e?.app?.lastScanned?.let { time ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.apk_scanned_at, DateFormat.getDateTimeInstance().format(Date(time))),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    HelpHint(stringResource(R.string.labels_current_snapshot) + "\n\n" + stringResource(R.string.apk_signer_note))
                                }
                            }
                        }
                    }
                }
                if (e == null || e.facts.isEmpty()) item(key = "empty") {
                    Text(stringResource(R.string.apk_not_scanned), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else apkDashboard(e, labelContext, labelVm, openKinds) { k -> openKinds = if (k in openKinds) openKinds - k else openKinds + k }
            }
        }
    }
}


@Composable
internal fun FactRow(fact: ApkFact, contacted: Boolean, labels: LabelContext?, vm: LabelViewModel) {
    var expanded by remember(fact.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        if (fact.kind == ApkFactKind.COVERAGE) {
            val label = when {
                fact.key == "dex_files_seen" -> R.string.apk_dex_count
                fact.value == "no_dex_odex_or_packed" -> R.string.apk_no_dex
                fact.value?.let { "cap" in it || "budget" in it || "size" in it } == true -> R.string.apk_cap
                else -> R.string.apk_read_gap
            }
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
        } else Text(fact.key, style = MaterialTheme.typography.bodyMedium)
        fact.value?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        fact.evidence?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
        if (contacted) Text(stringResource(R.string.apk_contacted), color = MaterialTheme.colorScheme.primary)
        labels?.relatedHosts?.get(fact.id)?.takeIf { it.isNotEmpty() }?.let { hosts ->
            Text(stringResource(R.string.apk_related_hosts, hosts.size, hosts.take(3).joinToString(", ") { it.summary.host.orEmpty() }), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
        }
        if (fact.kind in setOf(ApkFactKind.PERMISSION, ApkFactKind.ACTIVITY, ApkFactKind.SERVICE, ApkFactKind.RECEIVER, ApkFactKind.PROVIDER, ApkFactKind.ENDPOINT, ApkFactKind.SDK)) {
            ItemLabelMarkers(labels, "a:${fact.id}")
            TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.labels_details)) }
            if (expanded) ItemLabelDetails(labels, "a:${fact.id}", vm)
        }
    }
}

internal fun kindLabel(kind: ApkFactKind): Int = when (kind) {
    ApkFactKind.ACTIVITY -> R.string.apk_activities
    ApkFactKind.PERMISSION -> R.string.apk_permissions
    ApkFactKind.RECEIVER -> R.string.apk_receivers
    ApkFactKind.SERVICE -> R.string.apk_services
    ApkFactKind.PROVIDER -> R.string.apk_providers
    ApkFactKind.SDK -> R.string.apk_sdks
    ApkFactKind.ENDPOINT -> R.string.apk_endpoints
    ApkFactKind.NSC -> R.string.apk_nsc
    ApkFactKind.NATIVE_LIB -> R.string.apk_native
    ApkFactKind.PACKER -> R.string.apk_packers
    ApkFactKind.MANIFEST -> R.string.apk_manifest
    ApkFactKind.SIGNER -> R.string.apk_signers
    ApkFactKind.COVERAGE -> R.string.apk_coverage
}
