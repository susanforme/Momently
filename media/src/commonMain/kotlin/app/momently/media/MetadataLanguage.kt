package app.momently.media

/** The Chinese metadata setting means Simplified Chinese. Keep original provider tags in storage. */
fun metadataLanguageRank(tag: String, preferred: String): Int {
    val parts = tag.lowercase().replace('_', '-').split('-')
    val english = parts.first() == "en"
    val chinese = parts.first() == "zh"
    val priority = when {
        "hans" in parts -> 0
        "hant" in parts -> 5
        "cn" in parts || "sg" in parts -> 1
        "tw" in parts || "hk" in parts || "mo" in parts -> 5
        else -> 2
    }
    return when {
        english -> if (preferred.startsWith("zh", true)) 3 else 0
        chinese -> if (preferred.startsWith("zh", true)) priority else priority + 1
        else -> 4
    }
}
