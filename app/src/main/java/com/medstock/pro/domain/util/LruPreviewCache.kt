package com.medstock.pro.domain.util

/**
 * Simple thread-safe bounded LRU cache for previewed bills (View Bill optimization).
 * Prevents repeated Room SQLite queries and eliminates main-thread stutter when users
 * open/re-open recent sales or purchase bills. Pure Kotlin for JVM unit testing.
 */
class LruPreviewCache<K : Any, V : Any>(private val maxEntries: Int = 60) {
    private val map = object : LinkedHashMap<K, V>(maxEntries.coerceAtLeast(8), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}
