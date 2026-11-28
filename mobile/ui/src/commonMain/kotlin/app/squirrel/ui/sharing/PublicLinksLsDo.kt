package app.squirrel.ui.sharing

import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PublicLinkRow(
    @Doc("What revoke takes") val id: String,
    @Doc("\"Made 27 November 2026\"") val title: String,
    @Doc("\"Expires 4 December 2026 · Password\", \"Expired\" or \"No expiry\"") val meta: String,
)

@Serializable
data class PublicLinksView(
    @Doc("Whether this server makes public links; null until loaded") val enabled: Boolean? = null,
    @Doc("The links made so far, newest first") val links: List<PublicLinkRow> = emptyList(),
    @Doc("The Expires control: never, week or month") val expiry: String = "never",
    @Doc("The Password field has something in it (never the password itself)") val passwordSet: Boolean = false,
    val passwordError: String? = null,
    val error: String? = null,
    @Doc("A link is being made") val busy: Boolean = false,
    @Doc("The address of the link just made: shown once, then gone") val newUrl: String? = null,
)

/** What an agent can do in the Share sheet's Public link part (LS-DO). */
@Serializable
sealed interface PublicLinksIntent {
    @Serializable @SerialName("create") @Doc("Choose the expiry (never, week, month), type the password (empty: none) and tap Create link; newUrl then holds its address")
    data class Create(val expiry: String = "never", val password: String = "") : PublicLinksIntent

    @Serializable @SerialName("revoke") @Doc("Revoke one of links: it stops opening at once")
    data class Revoke(val id: String) : PublicLinksIntent
}

private fun expiryName(expiry: LinkExpiry) = expiry.name.lowercase()

internal fun publicLinksView(state: PublicLinksState) = PublicLinksView(
    enabled = state.enabled,
    links = state.links.map { PublicLinkRow(it.id, linkTitle(it), linkMeta(it)) },
    expiry = expiryName(state.expiry),
    passwordSet = state.password.isNotEmpty(),
    passwordError = state.passwordError,
    error = state.error,
    busy = state.busy,
    newUrl = state.newUrl,
)

/** The Share sheet's public links as an LS-DO screen ("public_links"), while the sheet is open. */
class PublicLinksLsDo(private val model: PublicLinksModel) : LsDoScreen<PublicLinksView, PublicLinksIntent> {
    override val lsdo = lsdoSpec<PublicLinksView, PublicLinksIntent>()
    override val state: StateFlow<PublicLinksView> = model.state.mapState(::publicLinksView)

    override suspend fun perform(intent: PublicLinksIntent): String? = when (intent) {
        is PublicLinksIntent.Create -> {
            val expiry = LinkExpiry.entries.firstOrNull { expiryName(it) == intent.expiry }
            if (expiry == null) "The expiry is never, week or month."
            else {
                model.setExpiry(expiry)
                model.setPassword(intent.password)
                model.createLink()
            }
        }
        is PublicLinksIntent.Revoke -> {
            val link = model.state.value.links.firstOrNull { it.id == intent.id }
            if (link == null) "No link \"${intent.id}\"." else model.revokeLink(link)
        }
    }

    override fun availableIntents(state: PublicLinksView): Set<String> = buildSet {
        if (state.enabled == true) add("create")
        if (state.links.isNotEmpty()) add("revoke")
    }

    override fun isBusy(state: PublicLinksView): Boolean = state.busy || (state.enabled == null && state.error == null)
}
