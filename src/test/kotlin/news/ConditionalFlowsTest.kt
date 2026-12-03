package news

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ConditionalFlowsTest {
    @Test fun `equal keys do not restart and switching clears data then cancels old work`() = runTest {
        val keys = MutableSharedFlow<String?>(replay = 1)
        val values = mutableListOf<String?>()
        val started = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            keys.flatMapLatestOrNull { key -> flow<String> {
                started += key
                try {
                    delay(100)
                    emit("result-$key")
                    awaitCancellation()
                } finally { stopped += key }
            } }.toList(values)
        }
        keys.emit(null)
        runCurrent()
        assertEquals(listOf<String?>(null), values)
        assertTrue(started.isEmpty())
        keys.emit("A")
        runCurrent()
        advanceTimeBy(100); runCurrent()
        assertEquals("result-A", values.last())
        keys.emit("A"); runCurrent()
        assertEquals(listOf("A"), started)
        keys.emit("B"); runCurrent()
        assertNull(values.last())
        assertEquals(listOf("A"), stopped)
        advanceTimeBy(100); runCurrent()
        assertEquals("result-B", values.last())
        keys.emit(null); runCurrent()
        assertNull(values.last())
        assertEquals(listOf("A", "B"), stopped)
        job.cancelAndJoin()
    }

    @Test fun `startWithNull precedes the first value`() = runTest {
        assertEquals(listOf(null, 42), flowOf(42).startWithNull().toList())
    }

    @Test fun `features subscribe conditionally and connection cancellation releases both`() = runTest {
        val store = NewsStore()
        store.publish(Post(4, "Related story", Topic.WEB, "Body"))
        val reader = ReaderSession()
        var relatedStarts = 0
        var commentStarts = 0
        var active = 0
        val sources = object : DetailSources {
            override fun watchRelated(topic: Topic) = flow {
                relatedStarts++; active++
                try { emitAll(store.watchRelated(topic)) } finally { active-- }
            }
            override fun watchComments(postId: Int) = flow {
                commentStarts++; active++
                try { emitAll(store.watchComments(postId)) } finally { active-- }
            }
        }
        val connection = CoroutineScope(coroutineContext + Job())
        try {
            val detail = DetailPresenter(store, 1, connection)
            val extras = DetailExtrasPresenter(sources, detail.state, reader.detailOptions, connection)
            runCurrent()
            assertEquals(0, active)
            assertEquals(FeatureUi.Disabled, extras.related.value)
            reader.setDetailOptions(DetailOptions(related = true, comments = true))
            runCurrent()
            assertEquals(2, active)
            assertEquals(listOf(4), assertIs<FeatureUi.Content<List<Post>>>(extras.related.value).value.map { it.id })
            store.publish(store.posts.value.first { it.id == 1 }.copy(revision = 2))
            runCurrent()
            assertEquals(1, relatedStarts)
            assertEquals(1, commentStarts)
            store.addComment(1, Comment("Reader", "A live comment"))
            runCurrent()
            assertEquals("A live comment", assertIs<FeatureUi.Content<List<Comment>>>(extras.comments.value).value.last().text)
            reader.setDetailOptions(DetailOptions(related = true))
            runCurrent()
            assertEquals(1, active)
            assertEquals(FeatureUi.Disabled, extras.comments.value)
        } finally { connection.cancel() }
        runCurrent()
        assertEquals(0, active)
    }

    @Test fun `changing dependency keys shows loading and cancels the previous source`() = runTest {
        val detail = MutableStateFlow(DetailUi(Post(1, "Web", Topic.WEB, "Body")))
        val options = MutableStateFlow(DetailOptions(true, true))
        val cancelled = mutableListOf<Int>()
        val sources = object : DetailSources {
            override fun watchRelated(topic: Topic) = flow<List<Post>> {
                delay(100)
                emit(listOf(Post(10, topic.label, topic, "Related")))
                awaitCancellation()
            }
            override fun watchComments(postId: Int) = flow {
                try {
                    delay(100)
                    emit(listOf(Comment("Reader", "Post $postId")))
                    awaitCancellation()
                } finally { cancelled += postId }
            }
        }
        val extras = DetailExtrasPresenter(sources, detail, options, backgroundScope)
        runCurrent()
        assertEquals(FeatureUi.Loading, extras.comments.value)
        advanceTimeBy(100); runCurrent()
        assertIs<FeatureUi.Content<*>>(extras.comments.value)
        detail.value = DetailUi(Post(2, "Kotlin", Topic.KOTLIN, "Body"))
        runCurrent()
        assertEquals(listOf(1), cancelled)
        assertEquals(FeatureUi.Loading, extras.comments.value)
        assertEquals(FeatureUi.Loading, extras.related.value)
        advanceTimeBy(100); runCurrent()
        assertEquals("Post 2", assertIs<FeatureUi.Content<List<Comment>>>(extras.comments.value).value.single().text)
    }
}
