package cn.partialy.pm.permission

import cn.partialy.pm.R

enum class PmPermission(val title: Int, val summary: Int, val basic: Boolean = false) {
    NOTIFICATION(R.string.permission_notification, R.string.permission_notification_summary, true),
    AUDIO(R.string.permission_audio, R.string.permission_audio_summary, true),
    FILES(R.string.permission_files, R.string.permission_files_summary, true),
    CAMERA(R.string.permission_camera, R.string.permission_camera_summary),
    MICROPHONE(R.string.permission_microphone, R.string.permission_microphone_summary),
    BLUETOOTH(R.string.permission_bluetooth, R.string.permission_bluetooth_summary),
    PHOTOS(R.string.permission_photos, R.string.permission_photos_summary),
    OVERLAY(R.string.permission_overlay, R.string.permission_overlay_summary),
    INSTALL(R.string.permission_install, R.string.permission_install_summary),
}

enum class PermissionStatus(val label: Int, val actionable: Boolean) {
    GRANTED(R.string.permission_granted, false),
    NOT_GRANTED(R.string.permission_not_granted, true),
    SETTINGS_REQUIRED(R.string.permission_settings_required, true),
    PARTIALLY_GRANTED(R.string.permission_partial, true),
    NOT_REQUIRED(R.string.permission_not_required, false),
    UNSUPPORTED(R.string.permission_unsupported, false),
}
