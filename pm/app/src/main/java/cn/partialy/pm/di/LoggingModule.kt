package cn.partialy.pm.di

import android.content.Context
import android.util.Log
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.logging.LogPolicyMapper
import cn.partialy.pm.logging.LogPolicyStore
import cn.partialy.pm.network.config.BootstrapRuntimePrefs
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.cleanup.LogRetentionManager
import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.db.LogEventDao
import cn.partialy.pm.logging.migration.LegacyLogMigrator
import cn.partialy.pm.logging.writer.LogBatchSink
import cn.partialy.pm.logging.writer.LogDispatcher
import cn.partialy.pm.logging.writer.SqliteLogBatchSink
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LoggingModule {

    @Provides
    @Singleton
    fun provideLogPolicyStore(@ApplicationContext context: Context): LogPolicyStore {
        val cachedPolicy = runCatching {
            BootstrapRuntimePrefs(context).readBootstrap()?.loggingPolicy?.let(LogPolicyMapper::fromDto)
        }.getOrNull()
        return if (cachedPolicy != null) LogPolicyStore(cachedPolicy) else LogPolicyStore()
    }

    @Provides
    @Singleton
    fun provideLogDbOpenHelper(@ApplicationContext context: Context): LogDbOpenHelper =
        LogDbOpenHelper(context)

    @Provides
    @Singleton
    fun provideLogEventDao(): LogEventDao = LogEventDao()

    @Provides
    @Singleton
    fun provideCrashSpool(@ApplicationContext context: Context): CrashSpool =
        CrashSpool(File(context.filesDir, CrashSpool.SPOOL_DIR_NAME))

    @Provides
    @Singleton
    fun provideLogBatchSink(
        dbHelper: LogDbOpenHelper,
        dao: LogEventDao,
    ): LogBatchSink = SqliteLogBatchSink(dbHelper, dao)

    @Provides
    @Singleton
    fun provideLogDispatcher(sink: LogBatchSink): LogDispatcher =
        LogDispatcher(
            sink = sink,
            internalErrorLogger = { msg, err ->
                Log.w("PmLogger", msg, err)
            },
        )

    @Provides
    @Singleton
    fun provideLogRetentionManager(
        @ApplicationContext context: Context,
        dbHelper: LogDbOpenHelper,
        dao: LogEventDao,
        policyStore: LogPolicyStore,
        crashSpool: CrashSpool,
        dispatcher: LogDispatcher,
    ): LogRetentionManager = LogRetentionManager(
        dbHelper = dbHelper,
        dao = dao,
        policyStore = policyStore,
        crashSpool = crashSpool,
        exportTempDir = File(context.filesDir, CrashSpool.EXPORT_DIR_NAME),
        dispatcher = dispatcher,
    )

    @Provides
    @Singleton
    fun provideLegacyLogMigrator(
        @ApplicationContext context: Context,
        dbHelper: LogDbOpenHelper,
        dao: LogEventDao,
        dispatcher: LogDispatcher,
        crashSpool: CrashSpool,
    ): LegacyLogMigrator = LegacyLogMigrator(
        context = context,
        logDbHelper = dbHelper,
        logEventDao = dao,
        dispatcher = dispatcher,
        crashSpool = crashSpool,
        appVersion = BuildConfig.VERSION_NAME,
    )

    @Provides
    @Singleton
    fun providePmLogger(
        policyStore: LogPolicyStore,
        dispatcher: LogDispatcher,
        crashSpool: CrashSpool,
    ): PmLogger = PmLogger(
        policyStore = policyStore,
        dispatcher = dispatcher,
        crashSpool = crashSpool,
        appVersion = BuildConfig.VERSION_NAME,
        isDebugBuild = BuildConfig.DEBUG,
    )
}
