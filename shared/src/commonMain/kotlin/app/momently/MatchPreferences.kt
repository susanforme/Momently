package app.momently

import androidx.compose.runtime.*
import app.momently.media.*

internal val currentMatchPolicy: MatchPolicy
    @Composable get() = LocalAppearance.current?.matching?.policy ?: MatchPolicy()

// Keep field order and the prompt choice together so a failed write never leaves a partial policy.
private const val MatchPolicyKey = "library.matching"

private fun MatchPolicy.encode(): String = buildList {
    add(mode.name)
    add(ask.toString())
    for ((kind, selected) in fields) add(kind.name + "=" + selected.joinToString(",") { it.name })
}.joinToString("|")

private fun decodePolicy(value: String): MatchPolicy {
    val parts = value.split('|')
    val fields = parts.drop(2).associate { part ->
        require('=' in part)
        val kind = MediaKind.valueOf(part.substringBefore('='))
        val selected = part.substringAfter('=').takeUnless { it.isEmpty() }
            ?.split(',')?.map { MatchField.valueOf(it) }.orEmpty()
        require(selected.distinct() == selected && matchFields(kind).containsAll(selected))
        kind to selected
    }
    return MatchPolicy(MatchMode.valueOf(parts.first()), fields, parts[1].toBooleanStrict())
}

@Stable
internal class MatchPreferences(private val store: AppearanceStore) {
    var policy by mutableStateOf(runCatching { store.read(MatchPolicyKey)?.let(::decodePolicy) }.getOrNull() ?: MatchPolicy())
        private set
    var failed by mutableStateOf(false)
        private set

    fun change(next: MatchPolicy) {
        failed = runCatching { store.write(MatchPolicyKey, next.encode()) }.isFailure
        if (!failed) policy = next
    }
}
