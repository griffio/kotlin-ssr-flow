package news

import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable

@Serializable
data class RegionUpdate(val target: String, val html: String)

// Rendering is distinct from presentation; equal fragments never cross the wire twice.
fun <T> regionUpdates(state: StateFlow<T>, target: String, render: (T) -> String): Flow<RegionUpdate> =
    state.map { RegionUpdate(target, render(it)) }.distinctUntilChanged()

