package cn.partialy.pm.activity

import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Compatibility entry for callers of the former standalone contribution history. */
class CredentialContributionHistoryActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CredentialContributionLoginActivity.start(this, CredentialContributionLoginActivity.TAB_MINE)
        finish()
    }

    companion object {
        fun start(context: Context) = CredentialContributionLoginActivity.start(context, CredentialContributionLoginActivity.TAB_MINE)
    }
}
