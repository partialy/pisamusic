package cn.partialy.pm.di

import android.content.Context
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.im.ImApiService
import cn.partialy.pm.im.ImSocketClient
import cn.partialy.pm.im.ImSocketTransport
import cn.partialy.pm.listen.ListenTogetherConfigApiService
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.api.KgLiteApiService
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
import cn.partialy.pm.network.kg.SharedPrefsDfidStore
import cn.partialy.pm.network.musicservice.MusicServiceApi
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.wy.WyApiService
import cn.partialy.pm.fault.PlaybackTraceInterceptor
import cn.partialy.pm.logging.network.NetworkLogEventListenerFactory
import cn.partialy.pm.logging.network.NetworkLogInterceptor
import cn.partialy.pm.logging.trace.traced
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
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
        level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
    }

    @Provides
    @Singleton
    fun provideNetworkLogEventListenerFactory(): NetworkLogEventListenerFactory =
        NetworkLogEventListenerFactory()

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
    fun provideDfidHolder(
        @ApplicationContext context: Context,
    ): DfidHolder = DfidHolder(SharedPrefsDfidStore(context))

    @Provides
    @Singleton
    fun provideSharedConnectionPool(): ConnectionPool =
        ConnectionPool(16, 5, TimeUnit.MINUTES)

    @Provides
    @Singleton
    fun provideSharedDispatcher(): Dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 12
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        @ApplicationContext context: Context,
        connectionPool: ConnectionPool,
        dispatcher: Dispatcher,
        runtimeEndpointInterceptor: RuntimeEndpointInterceptor,
        gatewaySignInterceptor: GatewaySignInterceptor,
        playbackTraceInterceptor: PlaybackTraceInterceptor,
        timingFactory: NetworkLogEventListenerFactory,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .eventListenerFactory(timingFactory)
            .addInterceptor(runtimeEndpointInterceptor)
            .addInterceptor(AuthInterceptor(attachAccountToken = false))
            .addInterceptor(gatewaySignInterceptor)
            .addInterceptor(NetworkLogInterceptor(context = context, clientName = "music_gateway", timingFactory = timingFactory))
            .addInterceptor(playbackTraceInterceptor)
            .addInterceptor(createHttpLogger())
            .build()
    }

    /**
     * 自有后端专用 client：持久诊断在 AES 外层查看业务信封，按白名单脱敏。
     * HTTP 调试拦截器仍在 AES 内层，不改变加密协议及 Retrofit 的明文响应。
     *
     * 音源直连走网关 client，Server 取链代理走系统加密 client。
     */
    @Provides
    @Singleton
    @Named("system_okhttp")
    fun provideSystemOkHttpClient(
        @ApplicationContext context: Context,
        systemServiceEndpointInterceptor: SystemServiceEndpointInterceptor,
        encryptionInterceptor: SystemEncryptionInterceptor,
        timingFactory: NetworkLogEventListenerFactory,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .eventListenerFactory(timingFactory)
            .addInterceptor(systemServiceEndpointInterceptor)
            .addInterceptor(NetworkLogInterceptor(context = context, clientName = "system", timingFactory = timingFactory))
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

    /** H5 代理明确控制凭证，不允许隐式账号、Cookie、重定向或非幂等请求自动重放。 */
    @Provides
    @Singleton
    @Named("h5_system_okhttp")
    fun provideH5SystemOkHttpClient(
        @ApplicationContext context: Context,
        systemServiceEndpointInterceptor: SystemServiceEndpointInterceptor,
        encryptionInterceptor: SystemEncryptionInterceptor,
        timingFactory: NetworkLogEventListenerFactory,
    ): OkHttpClient = OkHttpClient.Builder()
        .eventListenerFactory(timingFactory)
        .addInterceptor(systemServiceEndpointInterceptor)
        .addInterceptor(NetworkLogInterceptor(context = context, clientName = "h5_system", timingFactory = timingFactory))
        .addInterceptor(encryptionInterceptor)
        .addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val body = response.body
            try {
                if (body != null && (body.contentLength() > 2L * 1024 * 1024 ||
                        body.source().request(2L * 1024 * 1024 + 1))) {
                    throw java.io.IOException("响应体积超过限制")
                }
                response
            } catch (error: Exception) {
                response.close()
                throw error
            }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    /** 已由 server 签发的歌词临时 URL 专用；不得加入系统 AES 或音乐网关请求头。 */
    @Provides
    @Singleton
    @Named("cloud_asset_okhttp")
    fun provideCloudAssetOkHttpClient(
        @ApplicationContext context: Context,
        timingFactory: NetworkLogEventListenerFactory,
    ): OkHttpClient = OkHttpClient.Builder()
        .eventListenerFactory(timingFactory)
        .addInterceptor(NetworkLogInterceptor(context = context, clientName = "cloud_asset", timingFactory = timingFactory))
        // Network interceptor 会为每个重定向后的真实网络请求再次执行，拒绝 HTTPS 降级。
        .addNetworkInterceptor { chain ->
            require(chain.request().url.isHttps) { "cloud asset request must use HTTPS" }
            chain.proceed(chain.request())
        }
        .build()

    @Provides
    @Singleton
    fun provideSystemApiService(
        @Named("system_okhttp") okHttpClient: OkHttpClient,
    ): SystemApiService {
        return Retrofit.Builder()
            .baseUrl(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL)
            .callFactory(okHttpClient.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(SystemApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideImApiService(
        @Named("system_okhttp") okHttpClient: OkHttpClient,
    ): ImApiService {
        return Retrofit.Builder()
            .baseUrl(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL)
            .callFactory(okHttpClient.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ImApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideImSocketTransport(
        client: ImSocketClient,
    ): ImSocketTransport = client

    @Provides
    @Singleton
    fun provideListenTogetherConfigApiService(
        @ApplicationContext context: Context,
        systemServiceEndpointInterceptor: SystemServiceEndpointInterceptor,
        timingFactory: NetworkLogEventListenerFactory,
    ): ListenTogetherConfigApiService {
        val plainClient = OkHttpClient.Builder()
            .eventListenerFactory(timingFactory)
            .addInterceptor(systemServiceEndpointInterceptor)
            .addInterceptor(NetworkLogInterceptor(context = context, clientName = "listen_together", timingFactory = timingFactory))
            .addInterceptor(createHttpLogger())
            .build()
        return Retrofit.Builder()
            .baseUrl(SystemServiceEndpointInterceptor.PLACEHOLDER_BASE_URL)
            .callFactory(plainClient.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ListenTogetherConfigApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideKgApiService(
        okHttpClient: OkHttpClient,
        dfidHolder: DfidHolder,
    ): KgApiService {
        val kgClient = okHttpClient.newBuilder().apply {
            val list = interceptors()
            val signIndex = list.indexOfFirst { it is GatewaySignInterceptor }
            val dfidInterceptor = DfidInterceptor(dfidHolder)
            if (signIndex >= 0) list.add(signIndex, dfidInterceptor) else list.add(0, dfidInterceptor)
        }.build()
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.KG.placeholderBaseUrl)
            .callFactory(kgClient.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KgApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideKgLiteApiService(
        okHttpClient: OkHttpClient,
    ): KgLiteApiService {
        val client = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.KGL.placeholderBaseUrl)
            .callFactory(client.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KgLiteApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideWyApiService(
        okHttpClient: OkHttpClient,
    ): WyApiService {
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.WY.placeholderBaseUrl)
            .callFactory(okHttpClient.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WyApiService::class.java)
    }

    private fun buildMusicServiceRetrofit(okHttpClient: OkHttpClient): Retrofit {
        val client = okHttpClient.newBuilder().apply {
            interceptors().removeAll { it is HttpLoggingInterceptor }
            followRedirects(false)
            followSslRedirects(false)
        }.build()
        return Retrofit.Builder()
            .baseUrl(RuntimeEndpointKind.MS.placeholderBaseUrl)
            .callFactory(client.traced())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideMusicServiceApi(okHttpClient: OkHttpClient): MusicServiceApi =
        buildMusicServiceRetrofit(okHttpClient).create(MusicServiceApi::class.java)

    @Provides
    @Singleton
    fun provideQqApiService(okHttpClient: OkHttpClient): QqApiService =
        buildMusicServiceRetrofit(okHttpClient).create(QqApiService::class.java)


}
