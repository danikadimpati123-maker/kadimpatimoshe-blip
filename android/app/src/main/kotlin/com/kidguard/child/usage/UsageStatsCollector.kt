package com.kidguard.child.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import java.util.Calendar

data class CollectedAppUsage(
    val packageName: String,
    val totalForegroundMs: Long,
    val lastUsedMs: Long
)

class UsageStatsCollector(private val context: Context) {

    private val tag = "UsageStatsCollector"
    private val usageStatsManager: UsageStatsManager? =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    fun hasPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Retrieves top used apps starting from today's midnight (00:00:00) by default,
     * aggregating multiple interval buckets per package and filtering by lastTimeUsed.
     */
    fun getTopApps(limit: Int = 10, useTodayOnly: Boolean = true): List<CollectedAppUsage> {
        val manager = usageStatsManager ?: run {
            Log.w(tag, "UsageStatsManager not available on this device.")
            return emptyList()
        }

        return try {
            val end = System.currentTimeMillis()
            val start = if (useTodayOnly) {
                Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            } else {
                end - 7L * 24 * 60 * 60 * 1000L
            }

            val usageStats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                start,
                end
            ) ?: return emptyList()

            usageStats
                .filter { it.totalTimeInForeground > 0L && it.lastTimeUsed >= start }
                .groupBy { it.packageName }
                .mapNotNull { (pkg, entries) ->
                    if (pkg.isNullOrBlank()) return@mapNotNull null
                    val totalMs = entries.sumOf { it.totalTimeInForeground }
                    val latestLastUsed = entries.maxOfOrNull { it.lastTimeUsed } ?: 0L
                    CollectedAppUsage(
                        packageName = pkg,
                        totalForegroundMs = totalMs,
                        lastUsedMs = latestLastUsed
                    )
                }
                .sortedByDescending { it.totalForegroundMs }
                .take(limit)
        } catch (e: Exception) {
            Log.e(tag, "Error querying usage stats: ${e.message}", e)
            emptyList()
        }
    }

    fun getForegroundAppPackageName(): String? {
        val manager = usageStatsManager ?: return null

        return try {
            val now = System.currentTimeMillis()
            val start = now - 15_000L
            val usageEvents = manager.queryEvents(start, now) ?: return null

            var currentPackage: String? = null
            val event = UsageEvents.Event()

            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                    currentPackage = event.packageName
                }
            }
            currentPackage
        } catch (e: Exception) {
            Log.e(tag, "Error querying usage events: ${e.message}", e)
            null
        }
    }

    fun calculateTotalUsageToday(): Long {
        val manager = usageStatsManager ?: return 0L
        if (!hasPermission()) return 0L

        return try {
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            val start = calendar.timeInMillis
            val end = System.currentTimeMillis()

            val stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                start,
                end
            ) ?: return 0L

            stats.filter { it.totalTimeInForeground > 0 && it.lastTimeUsed >= start }
                .sumOf { it.totalTimeInForeground }
        } catch (e: Exception) {
            Log.e(tag, "Error calculating daily usage: ${e.message}", e)
            0L
        }
    }

    fun isDailyLimitExceeded(limitMs: Long): Boolean {
        if (limitMs <= 0) return false
        return calculateTotalUsageToday() > limitMs
    }
}
