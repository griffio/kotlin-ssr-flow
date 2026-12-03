package news

import kotlin.test.*

class ViewTest {
    @Test fun `HTML escapes story text`() {
        val post = Post(1, "<script>alert('x')</script>", Topic.WEB, "A & B\nSecond line")
        val html = detailRegion(DetailUi(post))
        assertContains(html, "&lt;script&gt;")
        assertFalse(html.contains("<script>"))
        assertContains(html, "A &amp; B")
    }
    @Test fun `editable form is outside the live summary`() {
        val page = topicsPage(ReaderSession(), false)
        assertTrue(page.indexOf("</form>") < page.indexOf("id=\"topics-summary\""))
        assertContains(page, "name=\"csrf\"")
        assertContains(page, "method=\"post\"")
    }
    @Test fun `empty feed and missing detail have useful content`() {
        assertContains(feedRegion(FeedUi(emptyList(), emptySet())), "Follow a topic")
        assertContains(detailRegion(DetailUi(null)), "no longer available")
    }
    @Test fun `detail controls remain outside streaming regions and comments are escaped`() {
        val reader = ReaderSession()
        val html = detailPage(DetailUi(Post(1, "Title", Topic.WEB, "Body")), 1, reader,
            FeatureUi.Loading, FeatureUi.Disabled)
        assertTrue(html.indexOf("</form>") < html.indexOf("id=\"related\""))
        assertTrue(html.lastIndexOf("</form>") < html.indexOf("id=\"comments\""))
        assertContains(html, "Loading related stories")
        val comments = commentsRegion(FeatureUi.Content(listOf(Comment("<script>", "A & B"))))
        assertContains(comments, "&lt;script&gt;")
        assertContains(comments, "A &amp; B")
    }
}
