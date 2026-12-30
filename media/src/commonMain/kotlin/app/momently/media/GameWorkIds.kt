package app.momently.media

/** Only explicitly related platform / edition records share a work identity. */
fun gameWorkIds(ids: Set<String>, relations: List<GameRelation>): Map<String, String> {
    val parent = ids.associateWith { it }.toMutableMap()
    fun root(id: String): String {
        var current = id
        while (parent.getValue(current) != current) {
            parent[current] = parent.getValue(parent.getValue(current))
            current = parent.getValue(current)
        }
        return current
    }
    for (relation in relations) {
        if (relation.type != GameRelationType.OTHER_PLATFORM && relation.type != GameRelationType.EDITION_OF) continue
        if (relation.sourceId !in ids || relation.targetId !in ids) continue
        val a = root(relation.sourceId)
        val b = root(relation.targetId)
        if (a != b) parent[maxOf(a, b)] = minOf(a, b)
    }
    return ids.associateWith(::root)
}
