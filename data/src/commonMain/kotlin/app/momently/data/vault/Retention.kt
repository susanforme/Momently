package app.momently.data.vault

import app.momently.media.RetainedVersion
import app.momently.media.VaultVersion

// Unlike the 100-row history page, this must reach the root. Each immutable manifest
// references its parent. Pruning any ancestor would break history traversal.
internal suspend fun auditRetention(
    head: String?, keepRecent: Int, pinned: Set<String>,
    inspect: suspend (String) -> Pair<VaultVersion, String?>,
): List<RetainedVersion> {
    require(keepRecent > 0)
    val pins = pinned.toSet()
    require(pins.all(objectName::matches))
    val seen = mutableSetOf<String>()
    val result = mutableListOf<RetainedVersion>()
    var next = head
    while (next != null) {
        val id = next
        check(objectName.matches(id) && seen.add(id) && seen.size <= 1000)
        val (version, parent) = inspect(id)
        check(version.id == id)
        result += RetainedVersion(version, result.size < keepRecent, id in pins, result.isNotEmpty())
        next = parent
    }
    require(seen.containsAll(pins))
    return result.toList()
}
