package app.plowmap.driver.data

import app.plowmap.driver.BuildConfig
import okhttp3.OkHttpClient

/** Process-wide HTTP client and API, shared by the screens and the tracking service. */
object Network {
    val client: OkHttpClient by lazy { PlowmapApi.defaultClient() }

    val api: PlowmapApi by lazy {
        PlowmapApi(
            client = client,
            userAgent = "PlowmapDriver/${BuildConfig.VERSION_NAME} (build ${BuildConfig.BUILD_NUMBER}; Android)",
        )
    }
}
