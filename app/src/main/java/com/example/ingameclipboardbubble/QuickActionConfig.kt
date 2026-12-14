package com.example.ingameclipboardbubble

/**
 * Sanitizes user-customized quick-action preferences before rendering.
 * Enabled actions missing from a stale/corrupt order are appended, never hidden.
 */
internal data class QuickActionConfig(
    val enabled: Set<Int>,
    val order: List<Int>
) {
    companion object {
        fun parse(enabledRaw: String?, orderRaw: String?, actionCount: Int = 4): QuickActionConfig {
            val valid = (0 until actionCount).toSet()
            fun parseIndexes(raw: String?): List<Int> =
                raw?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in valid }?.distinct()
                    ?: emptyList()

            val parsedEnabled = parseIndexes(enabledRaw)
            val enabled = if (enabledRaw == null || (enabledRaw.isNotBlank() && parsedEnabled.isEmpty())) {
                valid
            } else parsedEnabled.toSet()

            val savedOrder = parseIndexes(orderRaw).filter { it in enabled }
            val order = savedOrder + enabled.filter { it !in savedOrder }.sorted()
            return QuickActionConfig(enabled, order)
        }
    }
}
