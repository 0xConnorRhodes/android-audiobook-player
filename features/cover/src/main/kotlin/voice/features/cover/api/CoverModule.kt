package voice.features.cover.api

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.create
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.UserAgentFeatureFlagQualifier
import voice.core.ui.Tls
import java.util.concurrent.TimeUnit

@ContributesTo(AppScope::class)
interface CoverModule {

  @Provides
  @SingleIn(AppScope::class)
  fun client(
    @UserAgentFeatureFlagQualifier
    userAgent: FeatureFlag<String>,
  ): OkHttpClient = Tls.apply(
    OkHttpClient.Builder()
      // callTimeout bounds the whole call incl. DNS, which OkHttp's per-phase
      // timeouts do not cover: a stalled resolution otherwise hangs pushes for
      // minutes (observed 112s) while they hold CouchSync's syncMutex.
      .callTimeout(15, TimeUnit.SECONDS)
      .addInterceptor { chain ->
        chain.proceed(
          chain.request()
            .newBuilder()
            .addHeader(
              name = "User-Agent",
              value = userAgent.get(),
            )
            .build(),
        )
      },
  ).build()

  @Provides
  @SingleIn(AppScope::class)
  fun internalApi(client: OkHttpClient): InternalCoverApi {
    val json = Json {
      ignoreUnknownKeys = true
    }
    return Retrofit.Builder()
      .addConverterFactory(ScalarsConverterFactory.create())
      .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
      .baseUrl("https://duckduckgo.com/")
      .client(client)
      .build()
      .create()
  }
}
