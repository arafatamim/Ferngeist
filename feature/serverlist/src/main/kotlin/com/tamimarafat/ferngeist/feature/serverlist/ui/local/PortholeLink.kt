package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.gateway.porthole.portholeLaunchIntent

private const val PORTHOLE_RELEASES_URL = "https://github.com/Ferngeist/porthole/releases"

/** Where the user has to go when only Porthole can fix a phase. */
internal enum class PortholeLink(
    @param:StringRes val label: Int,
) {
    DOWNLOAD(R.string.serverlist_local_gateway_get_porthole),
    APP(R.string.serverlist_local_gateway_open_porthole),
}

@Composable
internal fun rememberPortholeOpener(): (PortholeLink) -> Unit {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    return remember(context, uriHandler) {
        { link ->
            val app = if (link == PortholeLink.APP) portholeLaunchIntent(context) else null
            if (app != null) context.startActivity(app) else uriHandler.openUri(PORTHOLE_RELEASES_URL)
        }
    }
}
