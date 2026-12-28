package io.github.lightheaded.lugu

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import io.github.lightheaded.lugu.core.ui.CoverTravelHost
import io.github.lightheaded.lugu.core.ui.CoverTravelScreen

/**
 * The app's `NavHost`, in which a cover can travel between two destinations.
 *
 * The host is inside the shell's Scaffold. So a cover on its way is drawn over the pages, and
 * under the mini player and the snackbar.
 */
@Composable
internal fun CoverNavHost(
    navController: NavHostController,
    startDestination: String,
    enterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition,
    exitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition,
    popEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition,
    popExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition,
    modifier: Modifier = Modifier,
    builder: NavGraphBuilder.() -> Unit,
) = CoverTravelHost {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = enterTransition,
        exitTransition = exitTransition,
        popEnterTransition = popEnterTransition,
        popExitTransition = popExitTransition,
        builder = builder,
    )
}

/**
 * A destination that a cover leaves from or arrives at.
 *
 * Only [Routes.ITEM] is a page that a cover arrives at. The others hold the cards.
 */
internal fun NavGraphBuilder.coverComposable(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable () -> Unit,
) = composable(route = route, arguments = arguments) { entry ->
    CoverTravelScreen(
        entryId = entry.id,
        arrivingItemId = if (route == Routes.ITEM) entry.arguments?.getString("itemId") else null,
        content = content,
    )
}
