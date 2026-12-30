package app.momently.media

/** A private reference to one binding, scoped to its server account. */
data class EditionBinding(val profileId: String, val remoteId: String)

data class EditionDraft(
    val name: String,
    val runtimeMinutes: Int? = null,
    val fileRef: String? = null,
    val binding: EditionBinding? = null,
) {
    init {
        require(name.isNotBlank() && name.length <= 128 && name.none { it.isISOControl() })
        require(runtimeMinutes == null || runtimeMinutes in 1..10080)
        require(fileRef == null || fileRef.isNotBlank() && fileRef.length <= 512 &&
            "://" !in fileRef && fileRef.none { it.isISOControl() })
    }
}

data class MovieEdition(val id: String, val details: EditionDraft, val positionTicks: Long = 0)
