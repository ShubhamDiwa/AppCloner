package com.diws.appcloner.ui.navigation

/**
 * Sealed class representing every screen destination in the app.
 *
 * Using a sealed class rather than raw strings ensures the Navigation
 * graph is exhaustive — the compiler will warn us if we forget a route.
 */
sealed class Screen(val route: String) {

    /** Home: list all installed apps + search */
    data object Home : Screen("home")

    /** Detail: show info about one app and offer the Clone button */
    data object AppDetail : Screen("app_detail/{packageName}") {
        fun createRoute(packageName: String) = "app_detail/$packageName"
    }

    /** Cloning: live progress screen (Phases 3–6) */
    data object Cloning : Screen("cloning/{packageName}") {
        fun createRoute(packageName: String) = "cloning/$packageName"
    }

    /** Cloned Apps: manage successfully installed clones */
    data object ClonedApps : Screen("cloned_apps")

    /** Settings: signing key & storage config */
    data object Settings : Screen("settings")
}
