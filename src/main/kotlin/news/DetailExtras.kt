package news

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*

data class Comment(val author: String, val text: String)
data class DetailOptions(val related: Boolean = false, val comments: Boolean = false)
sealed interface FeatureUi<out T> {
    data object Disabled : FeatureUi<Nothing>
    data object Loading : FeatureUi<Nothing>
    data class Content<T>(val value: T) : FeatureUi<T>
}
interface DetailSources {
    fun watchRelated(topic: Topic): Flow<List<Post>>
    fun watchComments(postId: Int): Flow<List<Comment>>
}

// Keep the key attached to each result: combine may briefly see a new key with old data.
// Only data belonging to the current key is allowed into the UI.
private fun <K : Any, T : Any> StateFlow<K?>.conditionalUi(
    scope: CoroutineScope,
    watch: (K) -> Flow<T>,
): StateFlow<FeatureUi<T>> {
    val results = flatMapLatestOrNull { key -> watch(key).map { key to it } }
    return combine(this, results) { key, result ->
        when {
            key == null -> FeatureUi.Disabled
            result == null || result.first != key -> FeatureUi.Loading
            else -> FeatureUi.Content(result.second)
        }
    }.stateIn(scope, SharingStarted.Eagerly, if (value == null) FeatureUi.Disabled else FeatureUi.Loading)
}

class DetailExtrasPresenter(
    sources: DetailSources,
    detail: StateFlow<DetailUi>,
    options: StateFlow<DetailOptions>,
    scope: CoroutineScope,
) {
    private val relatedKey = combine(detail, options) { ui, settings ->
        ui.post?.topic?.takeIf { settings.related }
    }.stateIn(scope, SharingStarted.Eagerly, detail.value.post?.topic?.takeIf { options.value.related })
    private val commentsKey = combine(detail, options) { ui, settings ->
        ui.post?.id?.takeIf { settings.comments }
    }.stateIn(scope, SharingStarted.Eagerly, detail.value.post?.id?.takeIf { options.value.comments })

    val related: StateFlow<FeatureUi<List<Post>>> = combine(relatedKey.conditionalUi(scope, sources::watchRelated), detail) { state, ui ->
            when (state) {
                is FeatureUi.Content -> FeatureUi.Content(state.value.filter { it.id != ui.post?.id })
                else -> state
            }
        }.stateIn(scope, SharingStarted.Eagerly,
            if (relatedKey.value == null) FeatureUi.Disabled else FeatureUi.Loading)
    val comments: StateFlow<FeatureUi<List<Comment>>> = commentsKey.conditionalUi(scope, sources::watchComments)
}
