package news

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class PresenterTest {
    @Test fun `feed reacts to subscriptions and posts while readers stay isolated`() = runTest {
        val store = NewsStore()
        val alice = ReaderSession()
        val bob = ReaderSession()
        val presenter = FeedPresenter(store, alice, backgroundScope)
        alice.subscribe(setOf(Topic.KOTLIN))
        runCurrent()
        assertEquals(listOf(2), presenter.state.value.posts.map { it.id })
        store.publish(Post(4, "New Kotlin story", Topic.KOTLIN, "Body"))
        runCurrent()
        assertEquals(listOf(4, 2), presenter.state.value.posts.map { it.id })
        assertEquals(Topic.entries.toSet(), bob.topics.value)
        alice.subscribe(emptySet())
        runCurrent()
        assertTrue(presenter.state.value.posts.isEmpty())
    }

    @Test fun `unrelated changes do not emit a detail region`() = runTest {
        val store = NewsStore()
        val presenter = DetailPresenter(store, 1, backgroundScope)
        val updates = mutableListOf<RegionUpdate>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            regionUpdates(presenter.state, "detail", ::detailRegion).toList(updates)
        }
        store.publish(Post(4, "Other story", Topic.SCIENCE, "Other"))
        runCurrent()
        assertEquals(1, updates.size)
        store.publish(store.posts.value.first { it.id == 1 }.copy(body = "Updated", revision = 2))
        runCurrent()
        assertEquals(2, updates.size)
        assertContains(updates.last().html, "Updated")
    }

    @Test fun `connection scope cancels all upstream subscriptions`() = runTest {
        val store = NewsStore()
        val connection = CoroutineScope(coroutineContext + Job())
        val ui = FeedPresenter(store, ReaderSession(), connection).state
        val collector = connection.launch { regionUpdates(ui, "feed", ::feedRegion).collect() }
        runCurrent()
        assertEquals(1, store.subscriptionCount.value)
        connection.cancel()
        collector.join()
        runCurrent()
        assertEquals(0, store.subscriptionCount.value)
    }
}
