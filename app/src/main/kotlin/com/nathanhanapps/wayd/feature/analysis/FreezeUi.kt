package com.nathanhanapps.wayd.feature.analysis

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nathanhanapps.wayd.R
import com.nathanhanapps.wayd.privilege.PackageNames
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FreezeViewModel @Inject constructor(private val freeze: AppFreeze) : ViewModel() {
    private val _notice = MutableStateFlow<Int?>(null)
    val notice = _notice.asStateFlow()

    fun allowed(): Boolean = freeze.allowed()
    fun frozen(pkg: String): Boolean = freeze.frozen(pkg)

    fun set(pkg: String, enabled: Boolean) {
        viewModelScope.launch {
            _notice.value = when {
                !freeze.set(pkg, enabled) -> R.string.ai_freeze_failed
                enabled -> R.string.ai_unfreeze_done
                else -> R.string.ai_freeze_done
            }
        }
    }
}

/** Shown under an AI "block app" or "disable app" suggestion when Shizuku or root is already granted. */
@Composable
fun FreezeAction(pkg: String, vm: FreezeViewModel = hiltViewModel()) {
    if (!PackageNames.isValid(pkg) || !vm.allowed()) return
    val notice by vm.notice.collectAsStateWithLifecycle()
    var confirm by remember(pkg) { mutableStateOf(false) }
    val frozen = remember(pkg, notice) { vm.frozen(pkg) }
    TextButton(onClick = { confirm = true }) { Text(stringResource(if (frozen) R.string.ai_unfreeze else R.string.ai_freeze)) }
    notice?.let { Text(stringResource(it)) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(if (frozen) R.string.ai_unfreeze else R.string.ai_freeze)) },
        text = { Text(stringResource(if (frozen) R.string.ai_unfreeze_body else R.string.ai_freeze_body)) },
        confirmButton = {
            TextButton(onClick = { confirm = false; vm.set(pkg, enabled = frozen) }) {
                Text(stringResource(if (frozen) R.string.ai_unfreeze else R.string.ai_freeze))
            }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.block_cancel)) } },
    )
}
