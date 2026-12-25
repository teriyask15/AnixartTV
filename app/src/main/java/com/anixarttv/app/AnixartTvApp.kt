package com.anixarttv.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.anixarttv.app.data.AnixApi
import com.anixarttv.app.data.Prefs
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AnixartTvApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        api = AnixApi(prefs)
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", AnixApi.ANIXART_USER_AGENT)
                    .build()
                chain.proceed(req)
            }
            .build()

        // Memory-conscious settings tuned for Yandex.TV / MT9256 (1.5-2 GB RAM)
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttp)
            .allowRgb565(true)
            .crossfade(160)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    companion object {
        lateinit var prefs: Prefs
            private set
        lateinit var api: AnixApi
            private set
    }
}
