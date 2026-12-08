package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class DataSettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, DataManagementActivity::class.java).putExtras(intent))
        finish()
    }

    companion object {
        fun start(context: Context) = DataManagementActivity.start(context)
    }
}
