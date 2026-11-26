package com.diws.appcloner.ui.home

import android.content.Context
import android.graphics.drawable.Drawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.Size

/**
 * Custom Coil [Fetcher] that resolves an [AppIconModel] (a package name + context)
 * into the app's launcher icon Drawable.
 *
 * This runs on Coil's background dispatcher, so it is safe to call
 * PackageManager from here without blocking the main thread.
 */
class AppIconFetcher(
    private val data: AppIconModel,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val pm = data.context.packageManager
        val icon: Drawable = try {
            pm.getApplicationIcon(data.packageName)
        } catch (e: Exception) {
            pm.defaultActivityIcon
        }
        return DrawableResult(
            drawable = icon,
            isSampled = false,
            dataSource = DataSource.MEMORY
        )
    }

    class Factory : Fetcher.Factory<AppIconModel> {
        override fun create(data: AppIconModel, options: Options, imageLoader: ImageLoader): Fetcher {
            return AppIconFetcher(data, options)
        }
    }
}
