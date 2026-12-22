package io.github.lightheaded.lugu.core.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler

/** What the reader sees when nothing on the phone takes a link. */
const val LINK_NOT_OPENED = "No app could open this link"

/**
 * Opens an address from a description outside lugu, in the browser or the app that owns it.
 *
 * The system throws when no app takes the address, and that must not take the page down. It
 * must not pass in silence either: a tap that does nothing reads as a broken app. The attempt
 * itself is the test, because Android 11 and later hide most installed apps from a question
 * asked first.
 *
 * A toast rather than a snackbar, because descriptions are drawn on pages with a snackbar
 * host and in the player, and the message must be the same in each.
 */
@Composable
fun rememberLinkOpener(): (String) -> Unit {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    return remember(uriHandler, context) {
        { address ->
            runCatching { uriHandler.openUri(address) }
                .onFailure { Toast.makeText(context, LINK_NOT_OPENED, Toast.LENGTH_SHORT).show() }
        }
    }
}
