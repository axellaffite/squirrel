package app.squirrel.ui.sharing

import app.squirrel.ui.testing.apiError
import app.squirrel.ui.testing.await
import app.squirrel.ui.testing.json
import app.squirrel.ui.testing.runReal
import app.squirrel.ui.testing.testApi
import app.squirrel.ui.testing.text
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PublicLinksModelTest {
    private fun link(id: String, password: Boolean = false, expires: String? = null) =
        """{"id":"$id","has_password":$password,"expired":false,"created_at":"2026-11-27T10:00:00Z"${expires?.let { ""","expires_at":"$it"""" } ?: ""}}"""

    private val sent = mutableListOf<String>()
    private val now = Instant.parse("2026-11-27T10:00:00Z")

    private suspend fun model(scope: CoroutineScope, enabled: Boolean = true, subject: Subject = Subject.Node("n1")) = PublicLinksModel(testApi { request ->
        val path = request.url.encodedPath
        when {
            path == "/api/public-links" && request.method == HttpMethod.Get -> {
                assertEquals("n1", request.url.parameters["node_id"])
                json("""{"enabled":$enabled,"links":[${link("old")}]}""")
            }
            path == "/api/public-links" -> {
                val body = request.text()
                sent += body
                if ("refuse me!!" in body) apiError(HttpStatusCode.UnprocessableEntity, "too_many_links", "This item has too many links.")
                else json("""{"link":${link("new", password = "\"password\":\"" in body, expires = "2026-12-04T10:00:00Z")},"url":"https://share.example/s/token"}""", HttpStatusCode.Created)
            }
            path == "/api/public-links/old" && request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
            else -> respondError(HttpStatusCode.NotFound)
        }
    }, subject, scope, now = { now })

    private fun scoped(block: suspend (CoroutineScope) -> Unit) = runReal {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { block(scope) } finally { scope.cancel() }
    }

    @Test
    fun theLinksMadeSoFarAreListed() = scoped { scope ->
        val model = model(scope)
        model.load()
        val state = model.state.await { it.enabled != null }
        assertEquals(true, state.enabled)
        assertEquals(listOf("old"), state.links.map { it.id })
    }

    @Test
    fun aServerWithoutAPublicAddressSaysSo() = scoped { scope ->
        val model = model(scope, enabled = false)
        model.load()
        assertEquals(false, model.state.await { it.enabled != null }.enabled)
    }

    @Test
    fun creatingShowsTheAddressOnceAndEmptiesTheFields() = scoped { scope ->
        val model = model(scope)
        model.load()
        model.state.await { it.enabled != null }
        model.setExpiry(LinkExpiry.Week)
        model.setPassword("open sesame please")
        assertNull(model.createLink())
        val state = model.state.value
        assertEquals("https://share.example/s/token", state.newUrl)
        assertEquals(listOf("new", "old"), state.links.map { it.id })
        assertEquals(LinkExpiry.Never, state.expiry)
        assertEquals("", state.password)
        val body = sent.single()
        assertTrue("\"node_id\":\"n1\"" in body, body)
        assertTrue("\"expires_at\":\"2026-12-04T10:00:00Z\"" in body, body)
        assertTrue("\"password\":\"open sesame please\"" in body, body)
    }

    @Test
    fun aLinkWithoutExpiryOrPasswordSendsNeither() = scoped { scope ->
        val model = model(scope)
        assertNull(model.createLink())
        val body = sent.single()
        assertFalse("expires_at\":\"" in body, body)
        assertFalse("password\":\"" in body, body)
    }

    @Test
    fun aShortPasswordIsRefusedBeforeAnythingIsSent() = scoped { scope ->
        val model = model(scope)
        model.setPassword("short")
        assertEquals("Use at least 10 characters, or leave it empty.", model.createLink())
        assertEquals("Use at least 10 characters, or leave it empty.", model.state.value.passwordError)
        assertTrue(sent.isEmpty())
        model.setPassword("shorter")
        assertNull(model.state.value.passwordError)
    }

    @Test
    fun theServersRefusalIsShownAndTheFieldsStay() = scoped { scope ->
        val model = model(scope)
        model.setPassword("refuse me!!")
        assertEquals("This item has too many links.", model.createLink())
        val state = model.state.value
        assertEquals("This item has too many links.", state.error)
        assertEquals("refuse me!!", state.password)
        assertNull(state.newUrl)
        assertFalse(state.busy)
    }

    @Test
    fun revokingRemovesTheLink() = scoped { scope ->
        val model = model(scope)
        model.load()
        val old = model.state.await { it.links.isNotEmpty() }.links.single()
        assertNull(model.revokeLink(old))
        assertTrue(model.state.value.links.isEmpty())
    }

    @Test
    fun theLsDoViewNeverHoldsThePassword() = scoped { scope ->
        val model = model(scope)
        model.setPassword("open sesame please")
        val view = publicLinksView(model.state.value)
        assertTrue(view.passwordSet)
        assertFalse("open sesame" in view.toString())
    }
}
