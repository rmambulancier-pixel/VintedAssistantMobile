package fr.vintedassistant.mobile.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.webkit.WebView
import java.util.Locale
import java.util.TimeZone

/** Description de l'appareil et de l'appli pour un rapport d'erreurs. Aucun identifiant ni donnée de compte. */
object DeviceReport {
    fun describe(context: Context, extra: List<String> = emptyList()): String = buildString {
        fun line(label: String, value: () -> Any?) {
            appendLine("$label : " + (runCatching { value() }.getOrNull() ?: "?"))
        }
        line("Appli") { ErrorStore.get(context).version }
        line("Appareil") { "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})" }
        line("Android") { "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), correctif ${Build.VERSION.SECURITY_PATCH}" }
        line("WebView") {
            if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } else null
        }
        line("Langue, fuseau") { "${Locale.getDefault()}, ${TimeZone.getDefault().id}" }
        line("Mémoire") {
            val am = context.getSystemService(ActivityManager::class.java)
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            "${mi.availMem / 1_048_576} Mo libres sur ${mi.totalMem / 1_048_576} Mo, faible : ${mi.lowMemory}, limite appli ${am.memoryClass} Mo"
        }
        line("Stockage libre") { "${StatFs(context.filesDir.path).availableBytes / 1_048_576} Mo" }
        line("Notifications autorisées") {
            if (Build.VERSION.SDK_INT >= 33) context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED else true
        }
        line("Lecture des notifications") {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")?.contains(context.packageName) == true
        }
        line("Hors économie de batterie") { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
        line("Taille des données") { context.filesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_048_576 }
        extra.forEach { appendLine(it) }
    }
}
