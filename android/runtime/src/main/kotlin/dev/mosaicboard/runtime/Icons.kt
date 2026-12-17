package dev.mosaicboard.runtime

/** Bundled 0f8 symbol names accepted by <icon name="..."/> and icon="...". */
object Icons {
    val NAMES: List<String> = listOf(
        "add", "apps", "back", "bag", "battery_0", "battery_1", "battery_2", "battery_3",
        "battery_4", "battery_5", "battery_alert", "beta", "block", "block-1", "book",
        "brush", "build", "camera", "chinese", "clock", "close", "code", "continue",
        "copy", "customize", "data", "delete", "delete_forever", "done", "down",
        "download", "drag", "dropdown", "english", "extension", "favorite", "file",
        "flag", "flex", "folder", "fullscreen", "fullscreen_exit", "hide", "hiragana",
        "history", "home", "home_classic", "image", "info", "katakana", "key", "korean",
        "laptop", "lnguage", "lock", "login", "logout", "max", "menu", "message", "min",
        "mobile", "old_korean", "open_in_new", "paste", "pause", "person", "play",
        "pointer", "protect", "refresh", "remove", "russian", "saetab", "search", "send",
        "sentaro", "settings", "show", "sickle", "star", "stopwatch", "study", "sun",
        "terminal", "text", "timer", "tv", "unlock", "up", "upload", "volt", "wifi_0",
        "wifi_1", "wifi_2", "wifi_3", "wifi_4", "wifi_5", "wifi_alert", "window",
    )

    private val SET = NAMES.toSet()

    fun isIconName(name: String): Boolean = SET.contains(name)
}
