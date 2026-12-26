package com.tamimarafat.ferngeist.feature.serverlist.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.core.common.R as CommonR

/** Where the gateway runs: its address, or "On this device" since the local one has none to show. */
@Composable
@ReadOnlyComposable
internal fun gatewayAddressLabel(gateway: GatewaySource): String =
    if (isLocalGatewayHost(gateway.host)) {
        stringResource(CommonR.string.common_on_this_device)
    } else {
        stringResource(R.string.serverlist_gateway_url_format, gateway.scheme, gateway.host)
    }

@Composable
@ReadOnlyComposable
internal fun gatewayRemoteModeLabel(mode: String): String =
    when (mode) {
        "local_only" -> stringResource(R.string.serverlist_payload_remote_local_only)
        else -> mode.replace('_', ' ')
    }
