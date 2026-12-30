package blbl.cat3399.core.prefs

enum class AutoSkipMode(val label: String) {
    ALWAYS("总是"),
    ONCE("仅一次"),
    MANUAL("手动"),
    MARK_ONLY("仅标记"),
    DISABLED("禁用");

    companion object {
        fun fromStored(value: String?, previouslySelected: Boolean): AutoSkipMode =
            entries.firstOrNull { it.name == value } ?: if (previouslySelected) ONCE else DISABLED
    }
}
