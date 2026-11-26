package com.diws.appcloner

import android.app.Application
import coil.Coil
import coil.ImageLoader
import com.diws.appcloner.ui.home.AppIconFetcher

/**
 * Application class — registers our custom Coil fetcher globally
 * so that [AppIconModel] data can be resolved anywhere in the app.
 *
 * Remember to add android:name=".AppClonerApplication" to the
 * <application> tag in AndroidManifest.xml.
 */
class AppClonerApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Register the custom AppIconFetcher with Coil's global image loader
        val imageLoader = ImageLoader.Builder(this)
            .components {
                add(AppIconFetcher.Factory())
            }
            .build()

        Coil.setImageLoader(imageLoader)
    }
}
