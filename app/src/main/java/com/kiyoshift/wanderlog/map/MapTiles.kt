package com.kiyoshift.wanderlog.map

import android.content.Context
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

/** Where the street map comes from, and what is sent to get it. */
object MapTiles {
    /**
     * The street style, shipped with the app and made by tools/make_map_styles.py:
     * OpenFreeMap's Liberty recolored to look like AWS Standard. It reads OpenFreeMap's tiles
     * and fonts; no account or API key is needed.
     */
    const val STYLE_URL = "asset://styles/street.json"

    /** Call before a map view is created. */
    fun initialize(context: Context) {
        MapLibre.getInstance(context.applicationContext)
        // Map tiles are the only network traffic. The map library would send the package name,
        // so requests carry the app's name only.
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "WanderLog")
                    .build()
                chain.proceed(request)
            }
            .build()
        HttpRequestUtil.setOkHttpClient(client)
    }
}
