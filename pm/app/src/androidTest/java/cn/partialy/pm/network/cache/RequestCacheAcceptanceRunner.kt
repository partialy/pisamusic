package cn.partialy.pm.network.cache

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/** For isolated cache acceptance only: do not start App's network and background workers. */
class RequestCacheAcceptanceRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, Application::class.java.name, context)
}
