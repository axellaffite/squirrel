package app.squirrel.ui.sharing

import app.squirrel.api.models.CreatePublicLinkRequest
import app.squirrel.api.models.PublicLinkDto
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.shared.api.bodyOrThrow
import app.squirrel.shared.api.okOrThrow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

data class PublicLinksState(
    /** Whether the server makes public links; null until loaded. */
    val enabled: Boolean? = null,
    val links: List<PublicLinkDto> = emptyList(),
    val expiry: LinkExpiry = LinkExpiry.Never,
    val password: String = "",
    val passwordError: String? = null,
    val error: String? = null,
    val busy: Boolean = false,
    /** The link just made: the only time its address is known. */
    val newUrl: String? = null,
)

/**
 * The Share sheet's public links of one folder, file or album: the links made so far, making one
 * (optional expiry and password; its address is shown once), revoking one.
 */
class PublicLinksModel(
    private val api: SquirrelApi,
    private val subject: Subject,
    private val scope: CoroutineScope,
    private val now: () -> Instant = { Clock.System.now() },
) {
    private val _state = MutableStateFlow(PublicLinksState())
    val state: StateFlow<PublicLinksState> = _state.asStateFlow()

    fun load() {
        scope.launch {
            when (val result = call { api.sharing.listPublicLinks(nodeId = subject.nodeId, albumId = subject.albumId).bodyOrThrow() }) {
                is Outcome.Ok -> _state.update { it.copy(enabled = result.value.enabled, links = result.value.links, error = null) }
                is Outcome.Failed -> _state.update { it.copy(error = result.message) }
            }
        }
    }

    fun setExpiry(value: LinkExpiry) = _state.update { it.copy(expiry = value) }

    fun setPassword(value: String) = _state.update { it.copy(password = value, passwordError = null) }

    fun create() {
        scope.launch { createLink() }
    }

    fun revoke(link: PublicLinkDto) {
        scope.launch { revokeLink(link) }
    }

    /** [create], awaited: the refusal, or null. The fields empty once it worked. */
    suspend fun createLink(): String? {
        val asked = _state.value
        linkPasswordProblem(asked.password)?.let { problem ->
            _state.update { it.copy(passwordError = problem) }
            return problem
        }
        _state.update { it.copy(busy = true, error = null, newUrl = null) }
        val request = CreatePublicLinkRequest(
            albumId = subject.albumId,
            nodeId = subject.nodeId,
            expiresAt = linkExpiresAt(asked.expiry, now()),
            password = asked.password.ifEmpty { null },
        )
        val result = call { api.sharing.createPublicLink(request).bodyOrThrow() }
        _state.update { s ->
            when (result) {
                is Outcome.Ok -> s.copy(busy = false, links = listOf(result.value.link) + s.links, newUrl = result.value.url, expiry = LinkExpiry.Never, password = "")
                is Outcome.Failed -> s.copy(busy = false, error = result.message)
            }
        }
        return (result as? Outcome.Failed)?.message
    }

    /** [revoke], awaited: the refusal, or null. */
    suspend fun revokeLink(link: PublicLinkDto): String? {
        _state.update { it.copy(error = null) }
        return when (val result = call { api.sharing.deletePublicLink(link.id).okOrThrow() }) {
            is Outcome.Ok -> null.also { _state.update { s -> s.copy(links = s.links.filterNot { it.id == link.id }) } }
            is Outcome.Failed -> result.message.also { message -> _state.update { it.copy(error = message) } }
        }
    }
}
