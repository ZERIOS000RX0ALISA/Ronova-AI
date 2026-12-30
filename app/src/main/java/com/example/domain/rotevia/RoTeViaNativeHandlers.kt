package com.example.domain.rotevia

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.util.Log
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.rotevia.RoTeViaNotificationListenerService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Layer 1 (rotevia_native) instant local handlers.
 * Note: `math_eval` runs server-side per Phase 2B contract.
 */
class RoTeViaNativeHandlers(
    private val context: Context,
    private val localStore: RoTeViaLocalStore
) {
    private val appContext = context.applicationContext

    fun execute(action: String, args: JSONObject = JSONObject()): RoTeViaResult<JSONObject> {
        if (!localStore.settings.value.rotevia.nativeLayerEnabled) {
            return RoTeViaResult.LayerDisabled("rotevia_native")
        }
        val effectiveArgs = flattenArgs(args)
        val resolvedAction = resolveActionName(action, args, effectiveArgs)
        return when (resolvedAction) {
            "battery_status" -> RoTeViaResult.Success(readBatteryStatus())
            "storage_network" -> RoTeViaResult.Success(readStorageAndNetwork())
            "read_notifications" -> RoTeViaResult.Success(readNotifications())
            "read_clipboard" -> RoTeViaResult.Success(readClipboard())
            "set_alarm_or_timer" -> setAlarmOrTimer(effectiveArgs)
            "read_file" -> readFileSafely(effectiveArgs.optString("path", ""))
            "open_app" -> openApp(effectiveArgs)
            else -> {
                logUnrecognizedNativeAction(resolvedAction, action, args)
                RoTeViaResult.Error("Unsupported rotevia_native action: $resolvedAction")
            }
        }
    }

    fun readBatteryStatus(): JSONObject {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100f / scale).toInt() else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val tempCelsius = if (tempTenths != Int.MIN_VALUE) tempTenths / 10.0 else null
        return JSONObject().apply {
            put("percentage", pct)
            put("is_charging", isCharging)
            if (tempCelsius != null) put("temperature_c", tempCelsius)
        }
    }

    fun readStorageAndNetwork(): JSONObject {
        val dataDir = Environment.getDataDirectory()
        val statFs = runCatching { StatFs(dataDir.path) }.getOrNull()
        val availMb = statFs?.let { it.availableBytes / (1024L * 1024L) } ?: -1L
        val totalMb = statFs?.let { it.totalBytes / (1024L * 1024L) } ?: -1L

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val networkType = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        return JSONObject().apply {
            put("available_storage_mb", availMb)
            put("total_storage_mb", totalMb)
            put("network_type", networkType)
            put("connected", networkType != "none")
        }
    }

    fun readNotifications(): JSONObject {
        val blacklist = localStore.appBlacklist
        val filtered = RoTeViaNotificationListenerService.getRecentNotificationsFiltered(blacklist)
        val arr = JSONArray().apply {
            filtered.forEach { n ->
                put(
                    JSONObject().apply {
                        put("package", n.packageName)
                        put("title", n.title)
                        put("text", n.text)
                        put("timestamp_ms", n.timestampMs)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("notifications", arr)
            put("listener_connected", RoTeViaNotificationListenerService.isConnected.value)
        }
    }

    fun readClipboard(): JSONObject {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = runCatching { cm?.primaryClip }.getOrNull()
        val text = if (clip != null && clip.itemCount > 0) {
            runCatching { clip.getItemAt(0).coerceToText(appContext)?.toString() }.getOrNull().orEmpty()
        } else {
            ""
        }
        return JSONObject().apply {
            put("text", text)
            put("has_text", text.isNotEmpty())
        }
    }

    fun setAlarmOrTimer(args: JSONObject): RoTeViaResult<JSONObject> {
        val hasSeconds = (args.has("seconds") && !args.isNull("seconds")) ||
            (args.has("duration_seconds") && !args.isNull("duration_seconds")) ||
            (args.has("length") && !args.isNull("length")) ||
            (args.has("minutes") && !args.isNull("minutes") && !args.has("hour"))
        val explicitKind = listOf("kind", "mode", "intent_type")
            .firstNotNullOfOrNull { key ->
                if (args.has(key) && !args.isNull(key)) {
                    args.optString(key, "").trim().lowercase().takeIf { it.isNotEmpty() && it != "null" }
                } else null
            }
        val kind = explicitKind ?: if (hasSeconds) "timer" else "alarm"
        val intent = if (kind == "timer") {
            val seconds = when {
                args.has("seconds") && !args.isNull("seconds") -> args.optInt("seconds", 60)
                args.has("duration_seconds") && !args.isNull("duration_seconds") -> args.optInt("duration_seconds", 60)
                args.has("length") && !args.isNull("length") -> args.optInt("length", 60)
                args.has("minutes") && !args.isNull("minutes") -> args.optInt("minutes", 1) * 60
                else -> 60
            }.coerceIn(1, 86_400)
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                args.optString("label", args.optString("message", "")).takeIf { it.isNotBlank() }?.let {
                    putExtra(AlarmClock.EXTRA_MESSAGE, it)
                }
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            val hour = args.optInt("hour", 7).coerceIn(0, 23)
            val minute = args.optInt("minute", args.optInt("minutes", 0)).coerceIn(0, 59)
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                args.optString("label", args.optString("message", "")).takeIf { it.isNotBlank() }?.let {
                    putExtra(AlarmClock.EXTRA_MESSAGE, it)
                }
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            appContext.startActivity(intent)
            RoTeViaResult.Success(
                JSONObject().apply {
                    put("status", "launched")
                    put("kind", kind)
                }
            )
        }.getOrElse { err ->
            RoTeViaResult.Error(err.localizedMessage ?: "Failed to launch alarm/timer intent.")
        }
    }

    fun openApp(args: JSONObject): RoTeViaResult<JSONObject> {
        val query = listOf("app_name", "package", "package_name", "pkg", "target", "app", "query", "name")
            .firstNotNullOfOrNull { key ->
                if (args.has(key) && !args.isNull(key)) {
                    args.optString(key, "").trim().takeIf {
                        it.isNotEmpty() &&
                            !it.equals("null", ignoreCase = true) &&
                            !it.equals("open_app", ignoreCase = true) &&
                            !it.equals("rotevia_native", ignoreCase = true)
                    }
                } else null
            }.orEmpty()
        if (query.isEmpty()) {
            return RoTeViaResult.Success(
                JSONObject().apply {
                    put("status", "not_found")
                    put("app_name", "")
                }
            )
        }

        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }
        }.getOrDefault(emptyList())

        val candidates = resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName?.trim().orEmpty()
            if (pkg.isEmpty() || localStore.isPackageBlacklisted(pkg)) return@mapNotNull null
            val label = runCatching { info.loadLabel(pm)?.toString()?.trim() }.getOrNull().orEmpty().ifBlank { pkg }
            label to pkg
        }.distinctBy { it.second }

        val matched = matchLaunchableApp(query, candidates)
        val matchedPkg = matched?.second
        val launchIntent = if (matchedPkg != null && !localStore.isPackageBlacklisted(matchedPkg)) {
            pm.getLaunchIntentForPackage(matchedPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            null
        }

        if (matchedPkg == null || launchIntent == null) {
            return RoTeViaResult.Success(
                JSONObject().apply {
                    put("status", "not_found")
                    put("app_name", query)
                }
            )
        }

        return runCatching {
            appContext.startActivity(launchIntent)
            RoTeViaResult.Success(
                JSONObject().apply {
                    put("status", "launched")
                    put("package", matchedPkg)
                }
            )
        }.getOrElse { err ->
            RoTeViaResult.Error(err.localizedMessage ?: "Unable to launch $matchedPkg.")
        }
    }

    /**
     * Reads text files strictly confined within safe user-accessible roots.
     * Prevents path traversal and blocks access to private app databases/preferences/secrets.
     */
    fun readFileSafely(rawPath: String, maxChars: Int = 8_000): RoTeViaResult<JSONObject> {
        val clean = rawPath.trim()
        if (clean.isEmpty()) return RoTeViaResult.Error("Missing file path.")

        val allowedRoots = buildAllowedFileRoots(appContext)
        val candidate = File(clean)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull()
            ?: return RoTeViaResult.Error("Invalid file path.")

        val isAllowed = allowedRoots.any { root ->
            val rootCanonical = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
            val targetPath = canonical.path
            targetPath == rootCanonical || targetPath.startsWith(rootCanonical + File.separator)
        }
        if (!isAllowed) {
            return RoTeViaResult.Error("Access denied: path is outside allowed user-accessible directories.")
        }
        if (!canonical.exists() || !canonical.isFile) {
            return RoTeViaResult.Error("File not found.")
        }
        return runCatching {
            val content = canonical.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(maxChars.coerceIn(100, 32_000))
                val read = reader.read(buf)
                if (read <= 0) "" else String(buf, 0, read)
            }
            RoTeViaResult.Success(
                JSONObject().apply {
                    put("path", canonical.path)
                    put("content", content)
                    put("truncated", canonical.length() > maxChars)
                }
            )
        }.getOrElse { err ->
            RoTeViaResult.Error(err.localizedMessage ?: "Unable to read file.")
        }
    }

    private fun logUnrecognizedNativeAction(
        resolvedAction: String,
        rawAction: String,
        rawArgs: JSONObject
    ) {
        val msg = "Unsupported rotevia_native action '$resolvedAction' (rawAction='$rawAction', args=$rawArgs)"
        runCatching { Log.d(TAG, msg) }
        runCatching {
            RonovaLogManager.getInstance().log(
                level = LogLevel.DEBUG,
                category = LogCategory.DIAGNOSTIC,
                eventName = "RoTeViaNativeUnrecognized",
                message = msg,
                component = TAG
            )
        }
    }

    companion object {
        private const val TAG = "RoTeViaNativeHandlers"
        private val ACTION_NAME_KEYS = listOf(
            "native_action",
            "tool",
            "action",
            "name",
            "handler",
            "sub_action",
            "method",
            "function",
            "command"
        )

        fun flattenArgs(rawArgs: JSONObject): JSONObject {
            val merged = JSONObject(rawArgs.toString())
            val nestedCandidates = listOfNotNull(
                rawArgs.optJSONObject("params"),
                rawArgs.optJSONObject("args"),
                rawArgs.optJSONObject("arguments"),
                rawArgs.optJSONObject("input"),
                rawArgs.optJSONObject("payload")
            )
            for (nested in nestedCandidates) {
                val keys = nested.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!nested.isNull(key)) {
                        merged.put(key, nested.opt(key))
                    }
                }
            }
            return merged
        }

        fun resolveActionName(
            explicitAction: String,
            rawArgs: JSONObject = JSONObject(),
            flattenedArgs: JSONObject = flattenArgs(rawArgs)
        ): String {
            val cleanExplicit = explicitAction.trim().lowercase()
            if (cleanExplicit.isNotEmpty() &&
                cleanExplicit != "rotevia_native" &&
                cleanExplicit != "native" &&
                cleanExplicit != "null"
            ) {
                return cleanExplicit
            }
            val containers = listOfNotNull(
                rawArgs.optJSONObject("params"),
                rawArgs.optJSONObject("args"),
                rawArgs.optJSONObject("arguments"),
                flattenedArgs,
                rawArgs
            )
            for (container in containers) {
                for (key in ACTION_NAME_KEYS) {
                    if (!container.has(key) || container.isNull(key)) continue
                    val rawVal = container.optString(key, "").trim()
                    val lower = rawVal.lowercase()
                    if (lower.isNotEmpty() &&
                        lower != "rotevia_native" &&
                        lower != "native" &&
                        lower != "null"
                    ) {
                        return lower
                    }
                }
            }
            return ""
        }

        fun matchLaunchableApp(
            query: String,
            candidates: List<Pair<String, String>>
        ): Pair<String, String>? {
            val clean = query.trim()
            if (clean.isEmpty()) return null
            return candidates.firstOrNull { (label, pkg) ->
                label.equals(clean, ignoreCase = true) || pkg.equals(clean, ignoreCase = true)
            } ?: candidates.firstOrNull { (label, pkg) ->
                label.startsWith(clean, ignoreCase = true) || pkg.startsWith(clean, ignoreCase = true)
            } ?: candidates.firstOrNull { (label, pkg) ->
                label.contains(clean, ignoreCase = true) || pkg.contains(clean, ignoreCase = true)
            }
        }

        fun buildAllowedFileRoots(context: Context): List<File> {
            val roots = mutableListOf<File>()
            context.getExternalFilesDir(null)?.let { roots.add(it) }
            context.filesDir?.let { roots.add(File(it, "shared")) }
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { roots.add(it) }
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)?.let { roots.add(it) }
            return roots
        }
    }
}
