package com.pusios.pots.devicecontrol

import android.content.Context
import android.content.Intent

/**
 * [AndroidAppCatalog] over PackageManager: the launcher apps the device exposes through the
 * manifest's `<queries>` entry (Android 11+ package visibility), and launching one of them by
 * its launcher intent.
 *
 * The agent lists only apps with a launcher activity — the same set the device's user sees —
 * and `app_launch` refuses anything outside that set, so a controller cannot start arbitrary
 * exported components of other apps. Installing APKs (`app_install`) is not offered.
 */
class AndroidPackageApps(private val context: Context) : AndroidAppCatalog {

    override fun listLaunchable(): List<AndroidAppEntry> {
        val packageManager = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        val seen = LinkedHashMap<String, AndroidAppEntry>()
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            val packageName = activity.packageName ?: continue
            val label = runCatching { info.loadLabel(packageManager).toString() }.getOrDefault(packageName)
            seen.putIfAbsent(packageName, AndroidAppEntry(packageName, label.ifBlank { packageName }))
        }
        return seen.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { entry -> entry.label })
    }

    override fun launch(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw IllegalStateException("app '$packageName' has no launcher activity the agent can start")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
