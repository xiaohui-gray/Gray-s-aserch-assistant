package com.hui.searchassistant

import android.app.Application
import android.content.Context
import android.webkit.WebView
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.hui.searchassistant.data.AppContainer

class App : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // debug 包开启 WebView 远程调试（chrome://inspect / CDP），release 保持关闭
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .crossfade(true)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("coil")).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
}

val Context.appContainer: AppContainer
    get() = (applicationContext as App).container
