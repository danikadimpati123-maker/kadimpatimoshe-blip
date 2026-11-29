package com.kidguard.child.sync

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.google.firebase.database.FirebaseDatabase
import com.kidguard.child.usage.UsageStatsCollector
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object AppUsageSync {
    private const val TAG = "AppUsageSync"
    private const val RTDB = "https://kidguard-3b499-default-rtdb.asia-southeast1.firebasedatabase.app"
    private val executor = Executors.newSingleThreadExecutor()
    private val isSyncing = AtomicBoolean(false)

    fun syncAppUsage(ctx: Context, limit: Int = 12) {
        if (!isSyncing.compareAndSet(false, true)) {
            Log.d(TAG, "App usage sync already in progress. Skipping duplicate trigger.")
            return
        }

        val appCtx = ctx.applicationContext
        val usageCollector = UsageStatsCollector(appCtx)
        if (!usageCollector.hasPermission()) {
            Log.w(TAG, "PACKAGE_USAGE_STATS permission not granted. Skipping app usage sync.")
            isSyncing.set(false)
            return
        }

        val code = (appCtx.getSharedPreferences("kidguard_prefs", 0).getString("pairing_code", null)
            ?: appCtx.getSharedPreferences("FlutterSharedPreferences", 0).getString("flutter.pairing_code", null))
            ?.trim()?.uppercase().orEmpty()

        if (code.isBlank()) {
            isSyncing.set(false)
            return
        }

        executor.execute {
            try {
                runCatching {
                    val stats = usageCollector.getTopApps(limit = limit)
                    if (stats.isEmpty()) return@runCatching

                    val db = FirebaseDatabase.getInstance(RTDB).getReference("devices/$code/appUsage")
                    val pm = appCtx.packageManager
                    val now = System.currentTimeMillis()

                    val appEntries = mutableMapOf<String, Any>()

                    for (stat in stats) {
                        val pkg = stat.packageName
                        val ms = stat.totalForegroundMs
                        if (ms <= 0L) continue

                        val appName = try {
                            val appInfo = pm.getApplicationInfo(pkg, 0)
                            pm.getApplicationLabel(appInfo).toString()
                        } catch (e: PackageManager.NameNotFoundException) {
                            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase(Locale.getDefault()) }
                        }

                        val hoursUsed = Math.round((ms / 3600000.0) * 100.0) / 100.0
                        val durationText = formatDurationFromMs(ms)
                        val category = resolveCategory(pkg)
                        val color = resolveColor(category)
                        val id = safeKey(pkg)
                        val lastUsed = if (stat.lastUsedMs > 0L) normMs(stat.lastUsedMs) else now

                        val item = mapOf(
                            "id" to id,
                            "packageName" to pkg,
                            "appName" to appName,
                            "category" to category,
                            "hoursUsed" to hoursUsed,
                            "durationText" to durationText,
                            "duration" to durationText,
                            "color" to color,
                            "icon" to "",
                            "lastUsed" to lastUsed,
                            "timestamp" to now
                        )

                        appEntries[id] = item
                    }

                    if (appEntries.isNotEmpty()) {
                        db.setValue(appEntries).addOnSuccessListener {
                            Log.d(TAG, "App usage successfully synchronized to RTDB for $code")
                        }.addOnFailureListener { err ->
                            Log.e(TAG, "Failed to sync app usage to RTDB: ${err.message}", err)
                        }
                    }
                }.onFailure {
                    Log.e(TAG, "Error during app usage sync task: ${it.message}", it)
                }
            } finally {
                isSyncing.set(false)
            }
        }
    }

    private fun formatDurationFromMs(ms: Long): String {
        val totalMins = Math.max(0L, Math.round(ms / 60000.0))
        val h = totalMins / 60
        val m = totalMins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    private fun safeKey(pkg: String): String =
        (pkg.ifBlank { "unknown_app" }).trim().replace(Regex("[.#$[\\]/]"), "_")

    private fun normMs(raw: Long): Long =
        if (raw in 1L..99_999_999_999L) raw * 1000L else raw

    private fun resolveCategory(pkg: String): String {
        val p = pkg.lowercase(Locale.getDefault())
        return when {
            listOf("whatsapp", "telegram", "signal", "viber", "wechat", "line", "kakao", "skype", "discord", "messenger").any(p::contains) -> "Messaging"
            listOf("instagram", "tiktok", "facebook", "twitter", "snapchat", "reddit", "linkedin", "youtube", "pinterest", "threads").any(p::contains) -> "Social"
            listOf("duolingo", "khan", "coursera", "quizlet", "classroom", "canvas", "photomath", "edx").any(p::contains) -> "Education"
            listOf("game", "roblox", "minecraft", "pubg", "brawlstars", "subwaysurf", "clash", "candycrush", "supercell", "epicgames").any(p::contains) -> "Games"
            listOf("chrome", "firefox", "browser", "opera", "edge").any(p::contains) -> "Browser"
            listOf("spotify", "music", "netflix", "prime", "player", "audio").any(p::contains) -> "Media"
            else -> "General"
        }
    }

    private fun resolveColor(category: String): String = when (category) {
        "Messaging" -> "#10B981"
        "Social" -> "#EC4899"
        "Education" -> "#3B82F6"
        "Games" -> "#8B5CF6"
        "Browser" -> "#F59E0B"
        "Media" -> "#EF4444"
        else -> "#6366F1"
    }
}
