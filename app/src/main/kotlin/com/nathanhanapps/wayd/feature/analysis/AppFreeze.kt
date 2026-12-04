package com.nathanhanapps.wayd.feature.analysis

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.nathanhanapps.wayd.core.db.ConsentRecord
import com.nathanhanapps.wayd.core.db.WaydDatabase
import com.nathanhanapps.wayd.feature.settings.RootProbe
import com.nathanhanapps.wayd.feature.settings.RootState
import com.nathanhanapps.wayd.privilege.Command
import com.nathanhanapps.wayd.privilege.PackageNames
import com.nathanhanapps.wayd.privilege.RootCommands
import com.nathanhanapps.wayd.privilege.ShizukuClient
import com.nathanhanapps.wayd.privilege.ShizukuState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Disables or re-enables one app for the current user. Uses an existing Shizuku grant, or root that was already granted. */
@Singleton
class AppFreeze @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shizuku: ShizukuClient,
    private val root: RootProbe,
    private val db: WaydDatabase,
) {
    fun allowed(): Boolean {
        shizuku.refresh()
        return shizuku.state.value == ShizukuState.READY || root.last() == RootState.AVAILABLE
    }

    fun frozen(pkg: String): Boolean = runCatching {
        val state = context.packageManager.getApplicationEnabledSetting(pkg)
        state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
    }.getOrDefault(false)

    /** Records consent, then disables or enables [pkg]. Returns false when the command is refused or fails. */
    suspend fun set(pkg: String, enabled: Boolean): Boolean {
        if (!canTouch(pkg)) return false
        val command = if (enabled) Command.EnableUser(pkg) else Command.DisableUser(pkg)
        val ok = when {
            shizuku.state.value == ShizukuState.READY -> shizuku.setAppEnabled(pkg, enabled)
            root.last() == RootState.AVAILABLE -> RootCommands.run(command.argv)
            else -> false
        }
        val feature = feature(pkg)
        val now = System.currentTimeMillis()
        if (ok && !enabled) db.consentDao().upsert(ConsentRecord(feature, 1, now, null))
        if (ok && enabled) db.consentDao().find(feature)?.let { db.consentDao().upsert(it.copy(revokedAt = now)) }
        return ok
    }

    private fun canTouch(pkg: String): Boolean {
        if (!PackageNames.isValid(pkg)) return false
        if (pkg == context.packageName || pkg.startsWith(context.packageName + ".")) return false
        if (pkg.startsWith("com.nathanhanapps.wayd")) return false
        return true
    }

    private fun feature(pkg: String) = "freeze-v1:${Process.myUid() / 100_000}:$pkg"
}
