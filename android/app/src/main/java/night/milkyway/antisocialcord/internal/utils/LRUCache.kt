package night.milkyway.antisocialcord.internal.utils

internal class LRUCache<T>(val maxSize: Int) {
    private val internalCache: MutableMap<String, T> = object : LinkedHashMap<String, T>(0, 0.75f, true) {
  		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?): Boolean {
            return size > maxSize
        }
    }

    @Synchronized
    fun put(key: String, value: T) {
        internalCache[key] = value
    }

    @Synchronized
    fun delete(key: String): Boolean {
        return internalCache.remove(key) != null
    }

    @Synchronized
    fun reset() {
        internalCache.clear()
    }

    @Synchronized
    fun get(key: String): T? {
        return internalCache[key]
    }

    @Synchronized
    fun size(): Long {
        return internalCache.size.toLong()
    }
}
