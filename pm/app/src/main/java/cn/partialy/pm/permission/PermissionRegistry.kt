package cn.partialy.pm.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

object PermissionRegistry {
    val firstLaunch = listOf(PmPermission.NOTIFICATION, PmPermission.AUDIO)

    fun audioPermission(sdk: Int = Build.VERSION.SDK_INT): String =
        if (sdk >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun legacyStoragePermissions(): Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    fun runtimePermissions(permission: PmPermission, sdk: Int = Build.VERSION.SDK_INT): Array<String> =
        when (permission) {
            PmPermission.NOTIFICATION -> if (sdk >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
            PmPermission.AUDIO -> arrayOf(audioPermission(sdk))
            PmPermission.FILES -> if (sdk < 30) legacyStoragePermissions() else emptyArray()
            PmPermission.CAMERA -> arrayOf(Manifest.permission.CAMERA)
            PmPermission.MICROPHONE -> arrayOf(Manifest.permission.RECORD_AUDIO)
            PmPermission.BLUETOOTH -> if (sdk >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()
            // 现有图片选择器使用 URI 授权，不额外申请全图库。
            PmPermission.PHOTOS, PmPermission.OVERLAY, PmPermission.INSTALL -> emptyArray()
        }

    fun appSettings(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    fun settingsIntents(context: Context, permission: PmPermission): List<Intent> {
        val uri = Uri.fromParts("package", context.packageName, null)
        val preferred = when (permission) {
            PmPermission.NOTIFICATION -> listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            PmPermission.FILES -> if (Build.VERSION.SDK_INT >= 30) listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            ) else emptyList()
            PmPermission.OVERLAY -> listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
            PmPermission.INSTALL -> listOf(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri))
            else -> emptyList()
        }
        return preferred + appSettings(context)
    }
}
