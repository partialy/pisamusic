package cn.partialy.pm.permission

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object PmPermissionManager {
    fun hasRuntime(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasAudio(context: Context): Boolean =
        hasRuntime(context, PermissionRegistry.audioPermission())

    fun hasFolderAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else PermissionRegistry.legacyStoragePermissions().all { hasRuntime(context, it) }

    fun hasNotification(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || hasRuntime(context, Manifest.permission.POST_NOTIFICATIONS)) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun status(context: Context, permission: PmPermission): PermissionStatus {
        val granted = when (permission) {
            PmPermission.NOTIFICATION -> hasNotification(context)
            PmPermission.AUDIO -> hasAudio(context)
            PmPermission.FILES -> hasFolderAccess(context)
            PmPermission.CAMERA -> {
                if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return PermissionStatus.UNSUPPORTED
                hasRuntime(context, Manifest.permission.CAMERA)
            }
            PmPermission.MICROPHONE -> {
                if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) return PermissionStatus.UNSUPPORTED
                hasRuntime(context, Manifest.permission.RECORD_AUDIO)
            }
            PmPermission.BLUETOOTH -> {
                if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)) return PermissionStatus.UNSUPPORTED
                if (Build.VERSION.SDK_INT < 31) return PermissionStatus.NOT_REQUIRED
                hasRuntime(context, Manifest.permission.BLUETOOTH_CONNECT)
            }
            PmPermission.PHOTOS -> {
                // 系统选择器无需广泛图库权限；若系统已授予，则如实展示。
                val image = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
                    else Manifest.permission.READ_EXTERNAL_STORAGE
                return if (hasRuntime(context, image)) PermissionStatus.GRANTED else PermissionStatus.NOT_REQUIRED
            }
            PmPermission.OVERLAY -> Settings.canDrawOverlays(context)
            PmPermission.INSTALL -> context.packageManager.canRequestPackageInstalls()
        }
        if (granted) return PermissionStatus.GRANTED
        if (permission == PmPermission.FILES &&
            context.contentResolver.persistedUriPermissions.any {
                it.isReadPermission && android.provider.DocumentsContract.isTreeUri(it.uri)
            }) return PermissionStatus.PARTIALLY_GRANTED
        val missing = PermissionRegistry.runtimePermissions(permission).filterNot { hasRuntime(context, it) }
        if (missing.isEmpty()) return PermissionStatus.SETTINGS_REQUIRED
        if (context is Activity && PermissionGuidePrefs(context).wasRequested(permission) &&
            missing.none { context.shouldShowRequestPermissionRationale(it) }) {
            return PermissionStatus.SETTINGS_REQUIRED
        }
        return PermissionStatus.NOT_GRANTED
    }

    fun missingForGuide(context: Context): List<PmPermission> =
        PermissionRegistry.firstLaunch.filter { status(context, it).actionable }
}
