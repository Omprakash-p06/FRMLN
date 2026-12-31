package com.frmln.camera.gpu

enum class RendererTier(val label: String) {
    FAST_GPU("Tiled RAW"),
    PORTABLE_GPU("Portable RAW"),
    CPU_FALLBACK("CPU RAW"),
    ;

    fun demoted(): RendererTier? =
        when (this) {
            FAST_GPU -> PORTABLE_GPU
            PORTABLE_GPU -> CPU_FALLBACK
            CPU_FALLBACK -> null
        }

    fun portable(): Boolean = this == PORTABLE_GPU

    companion object {
        fun parse(value: String?): RendererTier? = entries.firstOrNull { it.name == value }
    }
}

/**
 * Persistent renderer compatibility verdicts keyed by adapter, driver, shader, app version and OS.
 * The store is filesystem agnostic so its demotion and invalidation rules are JVM-testable.
 */
@Suppress("TooManyFunctions", "ReturnCount")
class RendererCompatibilityStore(
    private val storage: Storage,
    private val maxRecords: Int = MAX_RECORDS,
) {
    interface Storage {
        fun get(key: String): String?

        fun put(
            key: String,
            value: String?,
        )

        fun remove(key: String)

        fun keys(): Set<String>
    }

    data class Record(
        val key: String,
        val tier: RendererTier,
        val verifiedAtMs: Long,
    )

    private var failureCount: Int = readInt(KEY_FAILURES)

    fun lastTier(): RendererTier = RendererTier.parse(storage.get(KEY_LAST_TIER)) ?: RendererTier.FAST_GPU

    fun verifiedTier(key: String): RendererTier? {
        val raw = storage.get(recordKey(key)) ?: return null
        val parts = raw.split('|')
        if (parts.size != 2) return null
        val tier = RendererTier.parse(parts[0]) ?: return null
        if (tier == RendererTier.CPU_FALLBACK) return null
        return tier
    }

    fun record(key: String): Record? {
        val raw = storage.get(recordKey(key)) ?: return null
        val parts = raw.split('|')
        if (parts.size != 2) return null
        val tier = RendererTier.parse(parts[0]) ?: return null
        val at = parts[1].toLongOrNull() ?: return null
        return Record(key, tier, at)
    }

    fun records(): List<Record> =
        storage.keys()
            .filter { it.startsWith(RECORD_PREFIX) }
            .mapNotNull { recordKey -> record(recordKey.removePrefix(RECORD_PREFIX)) }

    fun storeVerified(
        key: String,
        tier: RendererTier,
        atMs: Long,
        resetFailures: Boolean = true,
    ) {
        storage.put(recordKey(key), "${tier.name}|$atMs")
        storage.put(KEY_LAST_TIER, tier.name)
        if (resetFailures) {
            failureCount = 0
            storage.put(KEY_FAILURES, "0")
        }
        trimRecords()
    }

    fun recordSuccess() {
        failureCount = 0
        storage.put(KEY_FAILURES, "0")
    }

    /**
     * Counts a runtime failure. Invalidates all pixel-verified verdicts immediately and demotes
     * the preferred tier after two consecutive failures.
     */
    fun recordFailure(): RendererTier {
        clearVerified()
        failureCount += 1
        if (failureCount >= FAILURES_BEFORE_DEMOTION) {
            failureCount = 0
            val next = lastTier().demoted() ?: RendererTier.CPU_FALLBACK
            storage.put(KEY_LAST_TIER, next.name)
        }
        storage.put(KEY_FAILURES, failureCount.toString())
        return lastTier()
    }

    fun clearVerified() {
        storage.keys().filter { it.startsWith(RECORD_PREFIX) }.forEach(storage::remove)
    }

    fun reset() {
        clearVerified()
        storage.remove(KEY_LAST_TIER)
        storage.remove(KEY_FAILURES)
        failureCount = 0
    }

    private fun trimRecords() {
        val all = records().sortedByDescending { it.verifiedAtMs }
        all.drop(maxRecords).forEach { storage.remove(recordKey(it.key)) }
    }

    private fun readInt(key: String): Int = storage.get(key)?.toIntOrNull() ?: 0

    private fun recordKey(key: String): String = RECORD_PREFIX + key

    companion object {
        const val KEY_LAST_TIER = "renderer.last_tier"
        const val KEY_FAILURES = "renderer.failures"
        const val RECORD_PREFIX = "renderer.record."
        const val FAILURES_BEFORE_DEMOTION = 2
        const val MAX_RECORDS = 8
    }
}

/**
 * In-memory storage for tests and fallback when preferences are unavailable.
 */
class MemoryStoreStorage : RendererCompatibilityStore.Storage {
    private val values = mutableMapOf<String, String>()

    override fun get(key: String): String? = values[key]

    override fun put(
        key: String,
        value: String?,
    ) {
        if (value == null) values.remove(key) else values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun keys(): Set<String> = values.keys.toSet()
}
