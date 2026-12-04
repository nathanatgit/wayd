package com.nathanhanapps.wayd.feature.analysis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.nathanhanapps.wayd.analysis.ActivityNames

/** Thanox Pro packages. Pro is preferred; the free package is the fallback. */
private val THANOX_PACKAGES = listOf("github.tornaco.android.thanos.pro", "github.tornaco.android.thanos")

/**
 * Copies the two class names Thanox Pro's 移花接木 page asks for, and can keep a small guide over that page.
 * WAYD does not write into Thanox.
 */
object ThanoxGuide {
    private var shown: android.view.View? = null

    fun launcherActivity(context: Context, pkg: String): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val info = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        if (info.packageName != pkg) return null
        return ActivityNames.full(pkg, info.name)
    }

    fun copy(context: Context, text: String, copied: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("activity", text))
        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
    }

    fun installed(context: Context): Boolean =
        THANOX_PACKAGES.any { runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess }

    fun canOverlay(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun requestOverlay(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** Shows the two fields over other apps, then opens Thanox. Returns false when Thanox is not installed. */
    fun open(context: Context, title: String, fromLabel: String, from: String, toLabel: String, to: String?, copy: String, close: String, copied: String): Boolean {
        val launch = THANOX_PACKAGES.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) } ?: return false
        if (canOverlay(context)) show(context.applicationContext, title, fromLabel, from, toLabel, to, copy, close, copied)
        runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return true
    }

    private fun show(context: Context, title: String, fromLabel: String, from: String, toLabel: String, to: String?, copy: String, close: String, copied: String) {
        val wm = context.getSystemService(WindowManager::class.java)
        shown?.let { runCatching { wm.removeView(it) } }
        val density = context.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xF0FFFFFF.toInt())
            }
        }
        column.addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(0xFF1A1A1A.toInt()) })
        column.addView(field(context, fromLabel, from, copy, copied, dp(8)))
        if (to != null) column.addView(field(context, toLabel, to, copy, copied, dp(8)))
        column.addView(Button(context).apply {
            text = close
            setOnClickListener {
                runCatching { wm.removeView(column) }
                if (shown === column) shown = null
            }
        })
        val params = WindowManager.LayoutParams(
            dp(300),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(48)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(column, params)
        shown = column
    }

    private fun field(context: Context, label: String, value: String, copyLabel: String, copied: String, gap: Int): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, gap, 0, 0)
            addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(0xFF555555.toInt()) })
            addView(TextView(context).apply { text = value; textSize = 13f; setTextColor(0xFF1A1A1A.toInt()) })
            addView(Button(context).apply {
                text = copyLabel
                setOnClickListener { copy(context, value, copied) }
            })
        }
}
