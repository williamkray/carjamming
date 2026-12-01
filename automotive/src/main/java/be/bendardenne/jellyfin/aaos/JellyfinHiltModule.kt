package be.bendardenne.jellyfin.aaos

import android.accounts.AccountManager
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.android.androidDevice
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo

@Module
@InstallIn(SingletonComponent::class)
class JellyfinHiltModule {

    @Provides
    fun provideJellyfin(@ApplicationContext appContext: Context): Jellyfin {
        val version =
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName

        return createJellyfin {
            clientInfo = ClientInfo(appContext.getString(R.string.app_name), version ?: "unknown")
            deviceInfo = androidDevice(appContext)
            context = appContext
            apiClientFactory = OkHttpFactory(bufferedClient())
        }
    }

    // The SDK reads response bodies on the calling thread, which for us is usually the main
    // thread: a body that hasn't fully arrived yet throws NetworkOnMainThreadException. Read it
    // here instead, on OkHttp's background thread, so the SDK only ever reads from memory.
    private fun bufferedClient() = Telemetry.instrument(OkHttpClient.Builder())
        .addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val body = response.body
            if (response.code == 101) response // websocket upgrade, nothing to buffer
            else response.newBuilder().body(body.bytes().toResponseBody(body.contentType())).build()
        }
        .build()

    @Provides
    fun provideAccountManager(@ApplicationContext appContext: Context): JellyfinAccountManager {
        return JellyfinAccountManager(AccountManager.get(appContext))
    }
}

