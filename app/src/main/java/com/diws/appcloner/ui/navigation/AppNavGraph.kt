package com.diws.appcloner.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.diws.appcloner.ui.clonedapps.ClonedAppsScreen
import com.diws.appcloner.ui.cloning.CloningScreen
import com.diws.appcloner.ui.details.AppDetailScreen
import com.diws.appcloner.ui.home.HomeScreen
import com.diws.appcloner.ui.settings.SettingsScreen

@Composable
fun AppNavGraph(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route,
        modifier = modifier
    ) {
        composable(Screen.Home.route) {
            HomeScreen(
                onAppSelected = { packageName ->
                    navController.navigate(Screen.AppDetail.createRoute(packageName))
                },
                onNavigateToSettings = {
                    navController.navigate(Screen.Settings.route)
                }
            )
        }

        composable(
            route = Screen.AppDetail.route,
            arguments = listOf(navArgument("packageName") { type = NavType.StringType })
        ) { backStackEntry ->
            val packageName = backStackEntry.arguments?.getString("packageName") ?: return@composable
            AppDetailScreen(
                packageName = packageName,
                onBack = { navController.popBackStack() },
                onStartCloning = {
                    navController.navigate(Screen.Cloning.createRoute(packageName))
                }
            )
        }

        composable(
            route = Screen.Cloning.route,
            arguments = listOf(navArgument("packageName") { type = NavType.StringType })
        ) { backStackEntry ->
            val packageName = backStackEntry.arguments?.getString("packageName") ?: return@composable
            CloningScreen(
                packageName = packageName,
                onBack = { navController.popBackStack() },
                onFinished = {
                    navController.navigate(Screen.ClonedApps.route) {
                        popUpTo(Screen.Home.route)
                    }
                }
            )
        }

        composable(Screen.ClonedApps.route) {
            ClonedAppsScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                onBack = { navController.popBackStack() }
            )
        }
    }
}
