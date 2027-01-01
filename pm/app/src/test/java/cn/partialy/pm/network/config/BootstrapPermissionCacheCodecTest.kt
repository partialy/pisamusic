package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapUserPermissions
import cn.partialy.pm.model.BootstrapVipPrivileges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BootstrapPermissionCacheCodecTest {
    @Test
    fun restoresFullPermissionSnapshot() {
        val original = BootstrapUserPermissions(
            policyRevision = 7,
            playEnabled = false,
            downloadEnabled = true,
            modules = mapOf("cloud_music" to false, "kl_auto" to false, "feedback" to true),
            vipPrivileges = BootstrapVipPrivileges(bypassDeviceQuota = true),
        )
        assertEquals(original, BootstrapPermissionCacheCodec.decode(BootstrapPermissionCacheCodec.encode(original)))
    }

    @Test
    fun restoresLegacyDownloadSettingAndMaintainsDefault() {
        assertEquals(BootstrapUserPermissions(downloadEnabled = false), BootstrapPermissionCacheCodec.decode("""{"downloadEnabled":false}"""))
        assertEquals(BootstrapUserPermissions(), BootstrapPermissionCacheCodec.decode("{}"))
        assertNull(BootstrapPermissionCacheCodec.decode("[]"))
    }
}
