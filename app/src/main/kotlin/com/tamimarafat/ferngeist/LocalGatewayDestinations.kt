package com.tamimarafat.ferngeist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayIntent
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayViewModel
import com.tamimarafat.ferngeist.feature.serverlist.ui.local.AddGatewayChoiceScreen
import com.tamimarafat.ferngeist.feature.serverlist.ui.local.LocalGatewayEffects
import com.tamimarafat.ferngeist.feature.serverlist.ui.local.LocalGatewayScreen
import com.tamimarafat.ferngeist.gateway.porthole.supportsLocalGateway

private const val ADD_GATEWAY_CHOICE_ROUTE = "add_gateway_choice"
private const val LOCAL_GATEWAY_ROUTE = "local_gateway"

/** Starts adding a gateway; a phone that cannot run one goes straight to pairing. */
internal fun NavHostController.addGateway() {
    navigate(if (supportsLocalGateway()) ADD_GATEWAY_CHOICE_ROUTE else ADD_GATEWAY_ROUTE)
}

internal fun NavGraphBuilder.localGatewayDestinations(navController: NavHostController) {
    composable(ADD_GATEWAY_CHOICE_ROUTE) {
        AddGatewayChoiceScreen(
            onNavigateBack = navController.popIfResumed(),
            onRunLocally = { navController.replaceChoiceWith(LOCAL_GATEWAY_ROUTE) },
            onPairRemote = { navController.replaceChoiceWith(ADD_GATEWAY_ROUTE) },
        )
    }
    composable(LOCAL_GATEWAY_ROUTE) { LocalGatewayDestination(navController) }
}

/** Both flows pop themselves once the gateway is saved, which must not land back on the choice. */
private fun NavHostController.replaceChoiceWith(route: String) {
    navigate(route) { popUpTo(ADD_GATEWAY_CHOICE_ROUTE) { inclusive = true } }
}

@Composable
private fun LocalGatewayDestination(navController: NavHostController) {
    val viewModel: LocalGatewayViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    LocalGatewayEffects(viewModel) { gatewayId ->
        // A fresh gateway has no agents in the list yet, so go where they are added.
        navController.navigate("gateway_agents/$gatewayId") {
            popUpTo(LOCAL_GATEWAY_ROUTE) { inclusive = true }
        }
    }
    LocalGatewayScreen(
        state = state,
        onNavigateBack = navController.popIfResumed(),
        onSetUp = { name -> viewModel.dispatch(LocalGatewayIntent.SetUp(name)) },
    )
}
