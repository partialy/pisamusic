package cn.partialy.pm.permission

import android.Manifest
import org.junit.Assert.*
import org.junit.Test

class PermissionRegistryTest {
    @Test fun mediaPermissionSwitchesAtAndroid13() {
        for (sdk in 29..32) {
            assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, PermissionRegistry.audioPermission(sdk))
            assertTrue(PermissionRegistry.runtimePermissions(PmPermission.NOTIFICATION, sdk).isEmpty())
        }
        for (sdk in 33..36) {
            assertEquals(Manifest.permission.READ_MEDIA_AUDIO, PermissionRegistry.audioPermission(sdk))
            assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                PermissionRegistry.runtimePermissions(PmPermission.NOTIFICATION, sdk))
        }
    }

    @Test fun allFilesAccessIsExplicitAndNeverInFirstLaunch() {
        assertEquals(listOf(PmPermission.NOTIFICATION, PmPermission.AUDIO), PermissionRegistry.firstLaunch)
        assertArrayEquals(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            PermissionRegistry.runtimePermissions(PmPermission.FILES, 29))
        for (sdk in 30..36) assertTrue(PermissionRegistry.runtimePermissions(PmPermission.FILES, sdk).isEmpty())
    }

    @Test fun nearbyDevicesIsOptionalAndRequiresRuntimePermissionFromAndroid12() {
        assertFalse(PmPermission.BLUETOOTH in PermissionRegistry.firstLaunch)
        for (sdk in 29..30) assertTrue(PermissionRegistry.runtimePermissions(PmPermission.BLUETOOTH, sdk).isEmpty())
        for (sdk in 31..36) assertArrayEquals(arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
            PermissionRegistry.runtimePermissions(PmPermission.BLUETOOTH, sdk))
    }

    @Test fun galleryPickerDoesNotRequireBroadPermission() {
        for (sdk in 29..36) assertTrue(PermissionRegistry.runtimePermissions(PmPermission.PHOTOS, sdk).isEmpty())
    }
}
