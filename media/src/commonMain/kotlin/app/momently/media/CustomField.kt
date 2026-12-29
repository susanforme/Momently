package app.momently.media

/** User-owned text scoped to one local media item. Labels keep their original case. */
data class CustomField(val name: String, val value: String) {
    init {
        require(validName(name) && validValue(value))
    }

    companion object {
        const val MAX_NAME = 64
        const val MAX_VALUE = 2048

        fun validName(text: String) = text.length in 1..MAX_NAME && text == text.trim() &&
            text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

        fun validValue(text: String) = text.length in 1..MAX_VALUE && text == text.trim() &&
            text.none { it.isISOControl() && it !in "\r\n\t" }
    }
}
