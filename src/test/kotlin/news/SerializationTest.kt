package news

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.test.*

class SerializationTest {
    @Test fun `region JSON round trips without raw SSE line breaks`() {
        val update = RegionUpdate("detail", "<section>One\nTwo \"quoted\"</section>")
        val encoded = Json.encodeToString(update)
        assertFalse(encoded.contains('\n'))
        assertEquals(update, Json.decodeFromString<RegionUpdate>(encoded))
    }
}
