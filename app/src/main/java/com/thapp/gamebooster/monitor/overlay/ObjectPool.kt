package com.thapp.gamebooster.monitor.overlay

class ObjectPool<T : Any>(
    private val capacity: Int,
    private val factory: () -> T,
    private val reset: (T) -> Unit = {},
) {

    private val pool = ArrayDeque<T>(capacity)

    fun acquire(): T {
        synchronized(pool) {
            val existing = pool.removeLastOrNull()
            if (existing != null) return existing
        }
        return factory()
    }

    fun release(item: T) {
        synchronized(pool) {
            if (pool.size >= capacity) return
            reset(item)
            pool.addLast(item)
        }
    }

    fun clear() {
        synchronized(pool) { pool.clear() }
    }

    val size: Int
        get() = synchronized(pool) { pool.size }
}
