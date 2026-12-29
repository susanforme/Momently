package app.momently.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

// A handle is only a registration key. Other connections never call into a driver being closed.
private class Handle(val file: String)
private typealias Observers = Map<Query.Listener, Set<String>>
private val registrations = MutableStateFlow<Map<Handle, Observers>>(emptyMap())

/**
 * Dispatch SQLDelight's post-commit notifications to observers on the same database in this process.
 * Own all three listener methods so a listener receives one signal even for multi-table writes.
 * All SQL and transaction handling stays with the platform driver.
 */
internal class ObservableDriver(private val delegate: SqlDriver, file: String) : SqlDriver by delegate {
    private val handle = Handle(file)

    init {
        registrations.update { it + (handle to emptyMap()) }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        registrations.update { all ->
            val observers = all[handle] ?: return@update all
            val keys = observers[listener].orEmpty() + queryKeys
            all + (handle to (observers + (listener to keys)))
        }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        registrations.update { all ->
            val observers = all[handle] ?: return@update all
            val keys = (observers[listener] ?: return@update all) - queryKeys
            val remaining = if (keys.isEmpty()) observers - listener else observers + (listener to keys)
            all + (handle to remaining)
        }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        for ((owner, observers) in registrations.value) {
            if (owner.file != handle.file) continue
            for ((listener, keys) in observers) {
                if (queryKeys.any { it in keys } && registrations.value[owner]?.get(listener) === keys) {
                    listener.queryResultsChanged()
                }
            }
        }
    }

    override fun close() {
        if (handle in registrations.getAndUpdate { it - handle }) delegate.close()
    }
}
