package cn.partialy.pm.nfc

import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.NdefMessage
import android.nfc.Tag
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import cn.partialy.pm.activity.SplashActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class NfcEntryActivity : BaseActivity() {
    @Inject lateinit var coordinator: NfcActionCoordinator
    private var executing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    @Suppress("DEPRECATION")
    private fun handle(intent: Intent) {
        val raw = intent.dataString
        val action = runCatching {
            if (intent.action != NfcAdapter.ACTION_NDEF_DISCOVERED || raw == null) return@runCatching null
            val tag = intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG) ?: return@runCatching null
            val message = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)?.firstOrNull() as? NdefMessage
            val uri = message?.records?.firstOrNull()?.toUri()?.toString()
            if (tag.id.isNotEmpty() && raw == uri) NfcActionProtocol.parse(raw) else null
        }.getOrNull()
        if (action == null) {
            finish()
            return
        }
        if (!coordinator.submit(action)) { if (!executing) finish(); return }
        if (!coordinator.initialized) {
            startActivity(Intent(this, SplashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        } else {
            executing = true
            val loading = PmMessage.loading(this, "正在获取音乐信息…")
            coordinator.consume(this) { success ->
                loading.dismiss()
                executing = false
                if (success) finish() else lifecycleScope.launch {
                    delay(2300L)
                    if (!executing) finish()
                }
            }
        }
    }
}
