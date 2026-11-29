package cn.partialy.pm.di

import android.content.Context
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.listen.ListenTogetherConfigApiService
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.config.BootstrapRuntimeCache
import cn.partialy.pm.network.config.BootstrapRuntimePrefs
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.RuntimeEndpointInterceptor
import cn.partialy.pm.network.config.RuntimeEndpointKind
import cn.partialy.pm.network.crypto.SystemEncryptionInterceptor
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.network.discovery.SystemServiceEndpointInterceptor
import cn.partialy.pm.network.gateway.GatewaySignInterceptor
import cn.partialy.pm.network.interceptor.AuthInterceptor
import cn.partialy.pm.network.kg.DfidHolder
import cn.partialy.pm.network.kg.DfidInterceptor
import cn.partialy.pm.network.kg.KgUrlProxyApiService
import cn.partialy.pm.network.kw.KwSearchApiService
import cn.partialy.pm.network.musicservice.MusicServiceApi
import cn.partialy.pm.network.wy.WyApiService
import cn.partialy.pm.network.wy.WyUrlProxyApiService
import cn.partialy.pm.fault.PlaybackTraceInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    private fun createHttpLogger() = HttpLoggingInterceptor().apply {
        listOf("Authorization", "x-pm-device-token", "x-pm-random", "Cookie", "Set-Cookie")
            .forEach { redactHeader(it) }
        level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY else HttpLoggingInterceptor.Level.NONE
    }

    @Provides
    @Singleton
    fun provideServiceDiscoveryManager(
        @ApplicationContext context: Context,
    ): ServiceDiscoveryManager = ServiceDiscoveryManager(
        context = context,
        embeddedBaseUrl = BuildConfig.SYSTEM_SERVICE_BASE_URL,
    )

    @Provides
    @Singleton
    fun provideBootstrapRuntimeCache(
        @ApplicationContext context: Context,
    ): BootstrapRuntimeCache = BootstrapRuntimePrefs(context)

    @Provides
    @Singleton
    fun provideDfidHolder(): DfidHolder = DfidHolder()

    @Provides
    @Singleton
    fun provideOkHttpClient(
        runtimeEndpointInterceptor: RuntimeEndpointInterceptor,
        gatewaySignInterceptor: GatewaySignInterceptor,
        playbackTraceInterceptor: PlaybackTraceInterceptor,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(runtimeEndpointInterceptor)
            .addInterceptor(AuthInterceptor(attachAccountToken = false))
            .addInterceptor(gatewaySignInterceptor)
            .addInterceptor(playbackTraceInterceptor)
            .addInterceptor(createHttpLogger())
            .build()
    }

    /**
     * 自有后端专用 client。加密拦截器要包在日志拦截器外层：
     * - 请求先由加密拦截器改写成 `{isEnc, encData}`，日志再打印密文。
     * - 响应先由日志打印服务端密文信封，最后再交给加密拦截器解密给 Retrofit。
     *
     * 音源直连走网关 client，Server 取链代理走系统加密 client。
     */
    @Provides
    @Singleton
    @Named("system_okhttp")
    fun provideSystemOkHttpClient(
        systemServiceEndpointInterceptor: SystemServiceEndpointInterceptor,
        encryptionInterceptor: SystemEncryptionInterceptor,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(systemServiceEndpointInterceptor)
            .addInterceptor { chain ->
                val request = chain.request()
                val proxyDownload = request.url.encodedPath.startsWith("/api/music/v2/") &&
                    request.url.queryParameter("purpose") == "download"
                if (proxyDownload) chain.withReadTimeout(65, java.util.concurrent.TimeUnit.SECONDS).proceed(request)
                else chain.proceed(request)
            }
            .addInterceptor(encryptionInterceptor)
            .addInterceptor(createHttpLogger())
            .addInterceptor(AuthInterceptor(attachAccountToken = true))
            .build()
    }

    /** 已由 server 签发的歌词临时 URL 专用；不得加入系统 AES 或音乐网关请求头。 */
    @Provides
    @Singleton
    @Named("cloud_asset_okhttp")
    fun provideCloudAssetOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        // Network interceptor 会为每个重定向后的真实网络请求再次执行，拒绝 HTTPS 降级。
        .addNetworkInterceptor { chain ->
            require(chain.request().url.isHttps) { "cloud asset request must use HTTPS" }
            chain.proceed(chain.request())
        }
        .build()

    /** 蓝源取链：附带 dfid（见 apidoc /register/dev） */
    @Provides
    @Singleton
    @Named("kg_proxy")
    fun provideKgProxyOkHttpClient(
        dfidHolder: DfidHolder,
        runtimeEndpointInterceptor: RuntimeEndpointInterceptor,
        gatewaySignInterceptor: GatewaySignInterceptor,
        playbackTraceInterceptor: PlaybackTraceInterceptor,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(runtimeEndpointInterceptor)
            .addInterceptor(AuthInterceptor(attachAccountToken = false))
            .addInterceptor(DfidInterceptor(dfidHolder))
            .addInterceptor(gatewaySignInterceptor)
            .addInterceptor(playbackTraceInterceptor)
            .addInterceptor(createHttpLogger())
            .build()
    }

    @Provides
    @Singleton
    fun provideSystemApiService(
        @Named("system_okhttp") okHttpClient: OkHttpClient,
    ): SystemApiService {
        return Retrofit.Builder()
            .baseUrl(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(SystemApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideListenTogetherConfigApiService(
        systemServiceEndpointInterceptor: SystemServiceEndpointInterceptor,
    ): ListenTogetherConfigApiService {
        val plainClient = OkHttpClient.Builder()
            .addInterceptor(systemServiceEndpointInterceptor)
            .addInterceptor(createHttpLogger())
            .build()
        return Retrofit.Builder()
            .baseUrl(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL)
            .client(plainClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ListenTogetherConfigApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideKgApiService(okHttpClient: OkHttpClient): KgApiService {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.KG.placeholderBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KgApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideKgUrlProxyApiService(
        @Named("kg_proxy") okHttpClient: OkHttpClient,
    ): KgUrlProxyApiService {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.PROXY.placeholderBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KgUrlProxyApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideWyApiService(
        okHttpClient: OkHttpClient,
    ): WyApiService {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.WY.placeholderBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WyApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideWyUrlProxyApiService(
        okHttpClient: OkHttpClient,
    ): WyUrlProxyApiService {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.PROXY.placeholderBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WyUrlProxyApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideMusicServiceApi(okHttpClient: OkHttpClient): MusicServiceApi {
        val client = okHttpClient.newBuilder().apply {
            interceptors().removeAll { it is HttpLoggingInterceptor }
            followRedirects(false)
            followSslRedirects(false)
        }.build()
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.MS.placeholderBaseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MusicServiceApi::class.java)
    }

    @Provides
    @Singleton
    @Named("kw_proxy")
    fun provideKwProxyRetrofit(
        okHttpClient: OkHttpClient,
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.KW.placeholderBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideKwSearchApiService(@Named("kw_proxy") retrofit: Retrofit): KwSearchApiService {
        return retrofit.create(KwSearchApiService::class.java)
    }

}
