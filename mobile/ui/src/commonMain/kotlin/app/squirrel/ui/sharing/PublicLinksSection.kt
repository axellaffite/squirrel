package app.squirrel.ui.sharing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.api.models.PublicLinkDto
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Alert
import app.squirrel.theme.components.AlertTone
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.Card
import app.squirrel.theme.components.IconButton
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.SegmentedControl
import app.squirrel.theme.components.TextField
import io.github.axellaffite.lsdo.compose.RegisterLsDo

/**
 * The Share sheet's "Public link" part: make a link anyone can open without an account (optional
 * expiry and password), send or copy its address while it is shown, revoke the links made so far.
 */
@Composable
fun PublicLinksSection(api: SquirrelApi, subject: Subject) {
    val scope = rememberCoroutineScope()
    val model = remember(subject) { PublicLinksModel(api, subject, scope) }
    LaunchedEffect(model) { model.load() }
    val state by model.state.collectAsStateWithLifecycle()
    val shareText = rememberShareText()
    val copyText = rememberCopyText()
    RegisterLsDo("public_links", remember(model) { PublicLinksLsDo(model) })
    val type = SquirrelTheme.type
    BasicText("Public link", style = type.cardTitle, modifier = Modifier.semantics { heading() })
    when (state.enabled) {
        null -> if (state.error == null) Loading()
        false -> BasicText("Public links are off on this server. An administrator turns them on by setting its public address.", style = type.caption)
        true -> {
            BasicText("Anyone with the link can view and download it, without an account.", style = type.caption)
            BasicText("Expires", style = type.fieldLabel)
            SegmentedControl(LinkExpiry.entries.map { it.label }, state.expiry.ordinal, onSelect = { model.setExpiry(LinkExpiry.entries[it]) })
            // Shown as typed: the owner passes it on with the link.
            TextField(
                value = state.password,
                onValueChange = model::setPassword,
                label = "Password (optional)",
                error = state.passwordError,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            )
            BasicText("$LINK_PASSWORD_MIN characters or more. You'll pass it on with the link.", style = type.caption)
            Button("Create link", onClick = model::create, enabled = !state.busy, full = true, icon = SquirrelIcon.Link)
        }
    }
    state.newUrl?.let { url ->
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
                BasicText("Link created. Send or copy it now: it won't be shown again.", style = type.label)
                SelectionContainer { BasicText(url, style = type.caption) }
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.space2)) {
                    Button("Send link", onClick = { shareText(url) }, icon = SquirrelIcon.Share)
                    Button("Copy", onClick = { copyText(url) }, variant = ButtonVariant.Secondary, icon = SquirrelIcon.Copy)
                }
            }
        }
    }
    state.error?.let { Alert(it, tone = AlertTone.Error) }
    state.links.forEach { link -> LinkRow(link, onRevoke = { model.revoke(link) }) }
}

/** One link made earlier: when, its expiry and password, and "Revoke the link made …". */
@Composable
private fun LinkRow(link: PublicLinkDto, onRevoke: () -> Unit) {
    val type = SquirrelTheme.type
    val title = linkTitle(link)
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(title, style = type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(linkMeta(link), style = type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(SquirrelIcon.X, label = "Revoke the link ${title.replaceFirstChar { it.lowercase() }}", onClick = onRevoke)
        }
    }
}
