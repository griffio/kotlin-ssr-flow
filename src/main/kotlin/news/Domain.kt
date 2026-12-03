package news

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import java.util.UUID

// Immutable values are both the presenter/view contract and StateFlow's equality boundary.
enum class Topic(val label: String) { KOTLIN("Kotlin"), WEB("Web"), SCIENCE("Science") }
data class Post(val id: Int, val title: String, val topic: Topic, val body: String, val revision: Int = 1)
data class FeedUi(val posts: List<Post>, val topics: Set<Topic>)
data class DetailUi(val post: Post?)
data class TopicsUi(val topics: Set<Topic>)

class NewsStore : DetailSources {
    private val mutablePosts = MutableStateFlow(listOf(
        Post(1, "A smaller, calmer web", Topic.WEB, "Send HTML first. Keep links and forms working, then stream small updates to the parts that change."),
        Post(2, "Making data flow visible", Topic.KOTLIN, "StateFlow and combine make dependencies explicit. Immutable UI values keep rendering predictable."),
        Post(3, "A window on the night sky", Topic.SCIENCE, "New instruments help researchers observe distant stars. Good science starts with patient observation.")
    ))
    val posts: StateFlow<List<Post>> = mutablePosts.asStateFlow()
    internal val subscriptionCount get() = mutablePosts.subscriptionCount
    private val mutableComments = MutableStateFlow((1..3).associateWith {
        listOf(Comment("Newsroom reader", "An interesting perspective. Thanks for sharing!"))
    })
    fun relatedSnapshot(post: Post): List<Post> = posts.value.filter { it.topic == post.topic && it.id != post.id }
    fun commentsSnapshot(postId: Int): List<Comment> = mutableComments.value[postId].orEmpty()
    override fun watchRelated(topic: Topic): Flow<List<Post>> = posts
        .map { stories -> stories.filter { it.topic == topic } }.distinctUntilChanged()
    override fun watchComments(postId: Int): Flow<List<Comment>> = mutableComments
        .map { it[postId].orEmpty() }.distinctUntilChanged()
    fun addComment(postId: Int, comment: Comment) {
        if (posts.value.none { it.id == postId }) return
        mutableComments.update { current ->
            val retained = current.filterKeys { id -> posts.value.any { it.id == id } }
            retained + (postId to (retained[postId].orEmpty() + comment).takeLast(10))
        }
    }
    fun publish(post: Post) = mutablePosts.update { old ->
        // Keep the three original stories addressable and bound the demo feed.
        (listOf(post) + old.filter { it.id != post.id }).let { all ->
            all.filter { it.id > 3 }.take(27) + all.filter { it.id <= 3 }
        }
    }
}

class ReaderSession(val id: String = UUID.randomUUID().toString()) {
    val csrf: String = UUID.randomUUID().toString()
    private val mutableTopics = MutableStateFlow(Topic.entries.toSet())
    val topics: StateFlow<Set<Topic>> = mutableTopics.asStateFlow()
    private val mutableDetailOptions = MutableStateFlow(DetailOptions())
    val detailOptions: StateFlow<DetailOptions> = mutableDetailOptions.asStateFlow()
    fun setDetailOptions(options: DetailOptions) { mutableDetailOptions.value = options }
    fun setDetailFeature(feature: String, enabled: Boolean) {
        mutableDetailOptions.update { current ->
            when (feature) {
                "related" -> current.copy(related = enabled)
                "comments" -> current.copy(comments = enabled)
                else -> current
            }
        }
    }
    fun subscribe(topics: Set<Topic>) { mutableTopics.value = topics.toSet() }
}

fun feedUi(posts: List<Post>, topics: Set<Topic>) = FeedUi(posts.filter { it.topic in topics }, topics)

// The caller owns this scope. Never use an application scope for a reader's presenter.
class FeedPresenter(store: NewsStore, reader: ReaderSession, scope: CoroutineScope) {
    val state: StateFlow<FeedUi> = combine(store.posts, reader.topics, ::feedUi)
        .stateIn(scope, SharingStarted.Eagerly, feedUi(store.posts.value, reader.topics.value))
}
class DetailPresenter(store: NewsStore, id: Int, scope: CoroutineScope) {
    val state: StateFlow<DetailUi> = store.posts.map { DetailUi(it.find { post -> post.id == id }) }
        .stateIn(scope, SharingStarted.Eagerly, DetailUi(store.posts.value.find { it.id == id }))
}
class TopicsPresenter(reader: ReaderSession, scope: CoroutineScope) {
    val state: StateFlow<TopicsUi> = reader.topics.map(::TopicsUi)
        .stateIn(scope, SharingStarted.Eagerly, TopicsUi(reader.topics.value))
}
