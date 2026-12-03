package news

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/** Emit null first so consumers can show a placeholder while the source loads. */
fun <T> Flow<T>.startWithNull(): Flow<T?> = onStart<T?> { emit(null) }

/** Absent keys cancel collection; equal keys keep it; new keys clear the old result. */
@OptIn(ExperimentalCoroutinesApi::class)
fun <K : Any, T : Any> Flow<K?>.flatMapLatestOrNull(transform: (K) -> Flow<T>): Flow<T?> =
    distinctUntilChanged().flatMapLatest<K?, T?> { key ->
        if (key == null) flowOf<T?>(null) else transform(key).startWithNull()
    }
