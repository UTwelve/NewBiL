package blbl.cat3399.core.prefs

internal enum class UpdateDestination(val key: String, val label: String) {
    CACHE("cache", "应用缓存"),
    DOWNLOADS("downloads", "下载 · Download"),
    DOCUMENTS("documents", "文档 · Documents");

    fun needsRuntimePermission(sdk: Int) = this != CACHE && sdk in 23..28

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: CACHE
    }
}
