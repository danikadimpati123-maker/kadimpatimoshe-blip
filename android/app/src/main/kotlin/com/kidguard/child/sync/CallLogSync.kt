package com.kidguard.child.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

object CallLogSync {
    private const val RTDB = "https://kidguard-3b499-default-rtdb.asia-southeast1.firebasedatabase.app"
    private const val TEN_DAYS_MS = 10L * 24L * 60L * 60L * 1000L

    fun syncRecentCalls(ctx: Context, limit: Int = 10, keepMax: Int = 40) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return
        val code = (ctx.getSharedPreferences("kidguard_prefs", 0).getString("pairing_code", null) ?: ctx.getSharedPreferences("FlutterSharedPreferences", 0).getString("flutter.pairing_code", null))?.trim()?.uppercase().orEmpty()
        if (code.isBlank()) return
        val appCtx = ctx.applicationContext
        Thread {
            runCatching {
                val now = System.currentTimeMillis(); val ref = FirebaseDatabase.getInstance(RTDB).getReference("devices/$code/callLogs")
                val proj = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DURATION, CallLog.Calls.DATE)
                appCtx.contentResolver.query(CallLog.Calls.CONTENT_URI, proj, null, null, "${CallLog.Calls.DATE} DESC")?.use { c ->
                    val iId = c.getColumnIndex(CallLog.Calls._ID); val iNum = c.getColumnIndex(CallLog.Calls.NUMBER); val iName = c.getColumnIndex(CallLog.Calls.CACHED_NAME)
                    val iType = c.getColumnIndex(CallLog.Calls.TYPE); val iDur = c.getColumnIndex(CallLog.Calls.DURATION); val iDate = c.getColumnIndex(CallLog.Calls.DATE)
                    var count = 0
                    while (c.moveToNext() && count < limit) {
                        val num = if (iNum >= 0) c.getString(iNum)?.trim().orEmpty() else ""
                        val ts = normMs(if (iDate >= 0) c.getLong(iDate) else 0L)
                        if (num.isEmpty() || ts <= 0L || now - ts > TEN_DAYS_MS) continue
                        val id = "call_${ts}_${if (iId >= 0) c.getString(iId).orEmpty().ifEmpty { "$count" } else "$count"}"
                        val type = when (if (iType >= 0) c.getInt(iType) else -1) { CallLog.Calls.OUTGOING_TYPE -> "outgoing"; CallLog.Calls.MISSED_TYPE -> "missed"; else -> "incoming" }
                        ref.child(id).updateChildren(mapOf("id" to id, "name" to (if (iName >= 0) c.getString(iName)?.trim()?.ifEmpty { null } else null ?: "Unknown Contact"), "number" to num, "type" to type, "duration" to (if (iDur >= 0) c.getLong(iDur).coerceAtLeast(0L) else 0L), "timestamp" to ts))
                        count++
                    }
                }
                trimOld(ref, now, keepMax)
            }
        }.start()
    }

    private fun normMs(raw: Long): Long = if (raw in 1L..99_999_999_999L) raw * 1000L else raw
    private fun extractTs(s: DataSnapshot): Long = normMs(when (val v = s.child("timestamp").value) { is Number -> v.toLong(); is String -> v.toLongOrNull() ?: 0L; else -> 0L })

    private fun trimOld(ref: DatabaseReference, now: Long, keepMax: Int) {
        ref.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val del = mutableMapOf<String, Any?>()
                val keep = mutableListOf<Pair<String, Long>>()
                snap.children.forEach { ch ->
                    val k = ch.key ?: return@forEach
                    val ts = extractTs(ch)
                    if (ts <= 0L || now - ts > TEN_DAYS_MS) del[k] = null else keep.add(k to ts)
                }
                if (keepMax > 0 && keep.size > keepMax) {
                    keep.sortByDescending { it.second }.let { s -> s.drop(keepMax).forEach { del[it.first] = null } }
                }
                if (del.isNotEmpty()) ref.updateChildren(del)
            }
            override fun onCancelled(e: DatabaseError) {}
        })
    }
}
