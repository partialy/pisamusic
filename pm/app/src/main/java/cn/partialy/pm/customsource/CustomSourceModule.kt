package cn.partialy.pm.customsource

import android.content.Context
import cn.partialy.pm.customsource.bridge.ScriptHttpBridge
import cn.partialy.pm.customsource.runtime.IsolatedRuntimeClient
import cn.partialy.pm.customsource.runtime.RuntimeScheduler
import cn.partialy.pm.customsource.resolver.AuthorizedCustomSourceResolver
import cn.partialy.pm.customsource.storage.CustomSourceStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CustomSourceModule {
    @Provides @Singleton
    fun provideStore(@ApplicationContext context:Context):CustomSourceStore =
        CustomSourceStore(File(context.noBackupFilesDir,"custom-sources"))

    @Provides @Singleton
    fun provideRuntime(@ApplicationContext context:Context):IsolatedRuntimeClient =
        IsolatedRuntimeClient(context)

    @Provides @Singleton
    fun provideScheduler(runtime:IsolatedRuntimeClient):RuntimeScheduler = RuntimeScheduler {script,request,timeout,network->runtime.run(script,request,timeout,network)}

    @Provides @Singleton
    fun provideResolver(store:CustomSourceStore,scheduler:RuntimeScheduler):AuthorizedCustomSourceResolver = AuthorizedCustomSourceResolver(store,scheduler)

    @Provides @Singleton
    fun provideManager(store:CustomSourceStore,scheduler:RuntimeScheduler):CustomSourceManager =
        CustomSourceManager(store,ScriptValidator{script->scheduler.run(script,network=true).capabilities},ScriptHttpBridge(),scheduler::onRegistryChanged)
}
