package com.lucent.player

import android.os.SystemClock

internal class FolderCache(private val now: () -> Long = { SystemClock.elapsedRealtime() }) {
    private data class Entry(val time: Long, val items: List<LocalMedia>)
    private val entries = LinkedHashMap<String, Entry>(8, .75f, true)

    fun get(key: String): List<LocalMedia>? {
        val entry = entries[key] ?: return null
        if (now() - entry.time >= 30_000 || now() < entry.time) { entries.remove(key); return null }
        return entry.items
    }

    fun put(key: String, items: List<LocalMedia>) {
        entries[key] = Entry(now(), items)
        while (entries.size > 6) entries.remove(entries.keys.first())
    }

    fun clear() = entries.clear()
}

