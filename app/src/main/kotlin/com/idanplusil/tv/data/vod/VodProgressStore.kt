package com.idanplusil.tv.data.vod

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Where an episode was left, as a fraction for the card and a position for the player. */
data class VodProgress(val positionMs: Long, val durationMs: Long, val updatedAt: Long) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * Resume points, keyed by episode key.
 *
 * Small and local on purpose: SharedPreferences, one entry per episode, the
 * oldest dropped past [MAX_ENTRIES]. A position is only worth keeping between
 * the first half-minute (nothing to resume) and the closing credits (finished);
 * outside that window the entry is removed, so a finished episode starts from
 * the top next time.
 */
class VodProgressStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("vod_progress", Context.MODE_PRIVATE)

    fun get(episodeKey: String): VodProgress? =
        prefs.getString(episodeKey, null)?.let(::decode)

    fun save(episodeKey: String, positionMs: Long, durationMs: Long, nowMillis: Long = System.currentTimeMillis()) {
        if (!isWorthResuming(positionMs, durationMs)) {
            if (prefs.contains(episodeKey)) prefs.edit { remove(episodeKey) }
            return
        }
        val all = prefs.all
        val evict = if (all.size >= MAX_ENTRIES && !all.containsKey(episodeKey)) {
            all.entries
                .mapNotNull { (k, v) -> (v as? String)?.let(::decode)?.let { k to it.updatedAt } }
                .minByOrNull { it.second }
                ?.first
        } else {
            null
        }
        prefs.edit {
            putString(episodeKey, "$positionMs|$durationMs|$nowMillis")
            if (evict != null) remove(evict)
        }
    }

    companion object {
        private const val MAX_ENTRIES = 300
        private const val MIN_POSITION_MS = 30_000L
        private const val FINISHED_FRACTION = 0.95

        fun isWorthResuming(positionMs: Long, durationMs: Long): Boolean =
            durationMs > 0 && positionMs >= MIN_POSITION_MS && positionMs < durationMs * FINISHED_FRACTION

        internal fun decode(raw: String): VodProgress? {
            val parts = raw.split('|')
            if (parts.size != 3) return null
            val position = parts[0].toLongOrNull() ?: return null
            val duration = parts[1].toLongOrNull() ?: return null
            val at = parts[2].toLongOrNull() ?: return null
            return VodProgress(position, duration, at)
        }
    }
}
