package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Update
import androidx.compose.ui.graphics.vector.ImageVector
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayFailure
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayPhase
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayStep
import com.tamimarafat.ferngeist.gateway.porthole.GatewayInstallPart

/**
 * Icon (null while work runs) and copy for one phase, and where in Porthole the user can fix it.
 * [body] is null when the title and the action already say it all.
 */
internal data class LocalGatewayCopy(
    val icon: ImageVector?,
    @param:StringRes val title: Int,
    @param:StringRes val body: Int? = null,
    val link: PortholeLink? = null,
)

/** Copy for the setup screen, where [configured] means this phone already has a saved gateway. */
internal fun LocalGatewayPhase.describe(configured: Boolean): LocalGatewayCopy? =
    when (this) {
        LocalGatewayPhase.Checking -> {
            null
        }

        LocalGatewayPhase.PortholeMissing -> {
            portholeMissing
        }

        LocalGatewayPhase.Ready -> {
            LocalGatewayCopy(
                icon = Icons.Rounded.Smartphone,
                title =
                    if (configured) {
                        R.string.serverlist_local_gateway_configured_title
                    } else {
                        R.string.serverlist_local_gateway_ready_title
                    },
                body =
                    if (configured) {
                        R.string.serverlist_local_gateway_configured_body
                    } else {
                        R.string.serverlist_local_gateway_ready_body
                    },
            )
        }

        is LocalGatewayPhase.Working -> {
            LocalGatewayCopy(
                icon = null,
                title = R.string.serverlist_local_gateway_working_title,
                body = R.string.serverlist_local_gateway_working_body,
            )
        }

        is LocalGatewayPhase.Failed -> {
            failure.describe()
        }
    }

/** Copy for the banner over a list, where a gateway that is merely ready is a stopped one. */
internal fun LocalGatewayPhase.describeInBanner(): LocalGatewayCopy =
    when (this) {
        LocalGatewayPhase.PortholeMissing -> {
            portholeMissing
        }

        is LocalGatewayPhase.Working -> {
            describeStep()
        }

        is LocalGatewayPhase.Failed -> {
            failure.describe()
        }

        LocalGatewayPhase.Checking, LocalGatewayPhase.Ready -> {
            LocalGatewayCopy(
                icon = Icons.Rounded.PowerOff,
                title = R.string.serverlist_local_gateway_stopped_title,
            )
        }
    }

private val portholeMissing =
    LocalGatewayCopy(
        icon = Icons.Rounded.InstallMobile,
        title = R.string.serverlist_local_gateway_missing_title,
        body = R.string.serverlist_local_gateway_missing_body,
        link = PortholeLink.DOWNLOAD,
    )

internal fun LocalGatewayPhase.Working.describeStep(): LocalGatewayCopy =
    when (step) {
        LocalGatewayStep.ACCESS -> {
            LocalGatewayCopy(
                icon = null,
                title = R.string.serverlist_local_gateway_access_title,
            )
        }

        LocalGatewayStep.INSTALL -> {
            LocalGatewayCopy(
                icon = null,
                title = R.string.serverlist_local_gateway_install_title,
                body =
                    when (part) {
                        null -> R.string.serverlist_local_gateway_install_body
                        GatewayInstallPart.PACKAGES -> R.string.serverlist_local_gateway_install_packages
                        GatewayInstallPart.NODE -> R.string.serverlist_local_gateway_install_node
                        GatewayInstallPart.GATEWAY -> R.string.serverlist_local_gateway_install_gateway
                    },
            )
        }

        LocalGatewayStep.START -> {
            LocalGatewayCopy(
                icon = null,
                title = R.string.serverlist_local_gateway_start_title,
            )
        }
    }

private fun LocalGatewayFailure.describe(): LocalGatewayCopy =
    when (this) {
        LocalGatewayFailure.ACCESS_REFUSED -> accessRefusedCopy
        LocalGatewayFailure.PERMISSION_NEEDED -> permissionNeededCopy
        LocalGatewayFailure.ACCESS_LOST -> accessLostCopy
        LocalGatewayFailure.PORTHOLE_UNAVAILABLE -> portholeUnavailableCopy
        LocalGatewayFailure.BUSY -> busyCopy
        LocalGatewayFailure.INSTALL_FAILED -> installFailedCopy
        LocalGatewayFailure.START_FAILED -> startFailedCopy
        LocalGatewayFailure.APP_OUTDATED -> appOutdatedCopy
    }

private val accessRefusedCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.Block,
        title = R.string.serverlist_local_gateway_refused_title,
        body = R.string.serverlist_local_gateway_refused_body,
    )

private val permissionNeededCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.NotificationsActive,
        title = R.string.serverlist_local_gateway_permission_title,
        body = R.string.serverlist_local_gateway_permission_body,
    )

private val accessLostCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.LinkOff,
        title = R.string.serverlist_local_gateway_lost_title,
        body = R.string.serverlist_local_gateway_lost_body,
    )

private val portholeUnavailableCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.Update,
        title = R.string.serverlist_local_gateway_unavailable_title,
        body = R.string.serverlist_local_gateway_unavailable_body,
        link = PortholeLink.DOWNLOAD,
    )

private val busyCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.HourglassEmpty,
        title = R.string.serverlist_local_gateway_busy_title,
        body = R.string.serverlist_local_gateway_busy_body,
        link = PortholeLink.APP,
    )

private val installFailedCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.CloudOff,
        title = R.string.serverlist_local_gateway_install_failed_title,
        body = R.string.serverlist_local_gateway_install_failed_body,
    )

private val startFailedCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.PowerOff,
        title = R.string.serverlist_local_gateway_start_failed_title,
        body = R.string.serverlist_local_gateway_start_failed_body,
        link = PortholeLink.APP,
    )

private val appOutdatedCopy =
    LocalGatewayCopy(
        icon = Icons.Rounded.Update,
        title = R.string.serverlist_local_gateway_outdated_title,
        body = R.string.serverlist_local_gateway_outdated_body,
    )
