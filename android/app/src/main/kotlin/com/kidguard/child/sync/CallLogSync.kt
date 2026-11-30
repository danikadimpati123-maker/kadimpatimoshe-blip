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

        val code = (
            ctx.getSharedPreferences("kidguard_prefs", Context.MODE_PRIVATE).getString("pairing_code", null)
                ?: ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
                    .getString("flutter.pairing_code", null)
            )?.trim()?.uppercase().orEmpty()
        if (code.isBlank()) return

        val appContext = ctx.applicationContext
        Thread {
            runCatching {
                val now = System.currentTimeMillis()
                val ref = FirebaseDatabase.getInstance(RTDB).getReference("devices/$code/callLogs")
                val projection = arrayOf(
                    CallLog.Calls._ID,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DURATION,
                    CallLog.Calls.DATE
                )

                appContext.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${CallLog.Calls.DATE} DESC"
                )?.use { cursor ->
                    val idIndex = cursor.getColumnIndex(CallLog.Calls._ID)
                    val numberIndex = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                    val nameIndex = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                    val typeIndex = cursor.getColumnIndex(CallLog.Calls.TYPE)
                    val durationIndex = cursor.getColumnIndex(CallLog.Calls.DURATION)
                    val dateIndex = cursor.getColumnIndex(CallLog.Calls.DATE)
                    var count = 0

                    while (cursor.moveToNext() && count < limit) {
                        val number = if (numberIndex >= 0) cursor.getString(numberIndex)?.trim().orEmpty() else ""
                        val timestamp = normMs(if (dateIndex >= 0) cursor.getLong(dateIndex) else 0L)
                        if (number.isEmpty() || timestamp <= 0L || now - timestamp > TEN_DAYS_MS) continue

                        val rawId = if (idIndex >= 0) cursor.getString(idIndex).orEmpty() else ""
                        val id = "call_${timestamp}_${rawId.ifEmpty { count.toString() }}"
                        val callType = when (if (typeIndex >= 0) cursor.getInt(typeIndex) else -1) {
                            CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                            CallLog.Calls.MISSED_TYPE -> "missed"
                            else -> "incoming"
                        }
                        val name = if (nameIndex >= 0) cursor.getString(nameIndex)?.trim()?.takeIf { it.isNotEmpty() } else null
                        val durationSeconds = if (durationIndex >= 0) cursor.getLong(durationIndex) else 0L

                        ref.child(id).updateChildren(
                            mapOf(
                                "id" to id,
                                "name" to (name ?: "Unknown Contact"),
                                "number" to number,
                                "type" to callType,
                                "duration" to durationSeconds,
                                "timestamp" to timestamp
                            )
                        )
                        count++
                    }
                }
                trimOld(ref, now, keepMax)
            }
        }.start()
    }

    private fun normMs(raw: Long): Long = if (raw in 1L..99_999_999_999L) raw * 1000L else raw

    private fun extractTs(snapshot: DataSnapshot): Long = normMs(
        when (val value = snapshot.child("timestamp").value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull() ?: 0L
            else -> 0L
        }
    )

    private fun trimOld(ref: DatabaseReference, now: Long, keepMax: Int) {
        ref.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val deletions = mutableMapOf<String, Any?>()
                val retained = mutableListOf<Pair<String, Long>>()
                snapshot.children.forEach { child ->
                    val key = child.key ?: return@forEach
                    val timestamp = extractTs(child)
                    if (timestamp <= 0L || now - timestamp > TEN_DAYS_MS) {
                        deletions[key] = null
                    } else {
                        retained.add(key to timestamp)
                    }
                }

                if (keepMax > 0 && retained.size > keepMax) {
                    retained.sortByDescending { it.second }
                    retained.drop(keepMax).forEach { (key, _) -> deletions[key] = null }
                }
                if (deletions.isNotEmpty()) ref.updateChildren(deletions)
            }

            override fun onCancelled(error: DatabaseError) = Unit
        })
    }
}
