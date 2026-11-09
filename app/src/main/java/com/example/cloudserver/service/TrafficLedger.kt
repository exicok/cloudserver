package com.example.cloudserver.service

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * All-time transfer total. Engine counters live and die with each listener, so this is the
 * only figure that survives a service restart; SharedPreferences avoids another schema bump.
 */
internal object TrafficLedger {
    private const val PREFS = "traffic"
    private const val KEY_TOTAL = "total_bytes"

    private val total = MutableStateFlow(0L)
    private var loaded = false

    fun totalFlow(context: Context): StateFlow<Long> = total.also { ensureLoaded(context) }

    @Synchronized
    fun record(context: Context, bytes: Long) {
        if (bytes <= 0L) return
        ensureLoaded(context)
        val next = total.value + bytes
        total.value = next
        preferences(context).edit().putLong(KEY_TOTAL, next).apply()
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        total.value = preferences(context).getLong(KEY_TOTAL, 0L)
        loaded = true
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
