package com.example.ui

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.service.JarvisAccess
import com.example.service.JarvisNotif

data class PermissionStatusItem(
    val id: String,
    val label: String,
    val granted: Boolean,
    val runtimePermission: String? = null,
    val openSettingsAction: ((Context) -> Unit)? = null
)

object PermissionsHelper {

    fun checkAll(context: Context): List<PermissionStatusItem> {
        val list = mutableListOf<PermissionStatusItem>()

        fun addRuntime(id: String, label: String, perm: String) {
            val ok = ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            list.add(PermissionStatusItem(id, label, ok, runtimePermission = perm))
        }

        addRuntime("mic", "Microphone (Wake & Voice)", Manifest.permission.RECORD_AUDIO)
        addRuntime("call", "Phone Call", Manifest.permission.CALL_PHONE)
        addRuntime("sms_send", "Send SMS", Manifest.permission.SEND_SMS)
        addRuntime("sms_recv", "Receive SMS", Manifest.permission.RECEIVE_SMS)
        addRuntime("contacts", "Contacts", Manifest.permission.READ_CONTACTS)
        addRuntime("phone_state", "Phone State (Caller ID)", Manifest.permission.READ_PHONE_STATE)
        addRuntime("call_log", "Call Log", Manifest.permission.READ_CALL_LOG)
        addRuntime("calendar", "Calendar (Read/Write)", Manifest.permission.WRITE_CALENDAR)
        addRuntime("location", "Location (Weather/SOS)", Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addRuntime("notif_post", "Post Notifications", Manifest.permission.POST_NOTIFICATIONS)
            addRuntime("media_img", "Media (Images)", Manifest.permission.READ_MEDIA_IMAGES)
            addRuntime("media_vid", "Media (Video)", Manifest.permission.READ_MEDIA_VIDEO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            addRuntime("bt", "Bluetooth Connect", Manifest.permission.BLUETOOTH_CONNECT)
        }

        // Special System Permissions
        list.add(
            PermissionStatusItem(
                id = "overlay",
                label = "Display Over Apps (Android 15 launches)",
                granted = Settings.canDrawOverlays(context),
                openSettingsAction = { ctx ->
                    ctx.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            )
        )
        list.add(
            PermissionStatusItem(
                id = "accessibility",
                label = "Accessibility Service (Phone Control)",
                granted = JarvisAccess.instance != null,
                openSettingsAction = { ctx ->
                    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            )
        )
        list.add(
            PermissionStatusItem(
                id = "notif_access",
                label = "Notification Access (Read/Reply)",
                granted = JarvisNotif.instance != null,
                openSettingsAction = { ctx ->
                    ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            )
        )
        list.add(
            PermissionStatusItem(
                id = "usage",
                label = "Usage Access (Screen Time Monitor)",
                granted = hasUsageStatsPermission(context),
                openSettingsAction = { ctx ->
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            )
        )
        list.add(
            PermissionStatusItem(
                id = "write_settings",
                label = "Write System Settings (Brightness)",
                granted = Settings.System.canWrite(context),
                openSettingsAction = { ctx ->
                    ctx.startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            list.add(
                PermissionStatusItem(
                    id = "all_files",
                    label = "All-Files Access (File Manager)",
                    granted = Environment.isExternalStorageManager(),
                    openSettingsAction = { ctx ->
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure {
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                )
            )
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        list.add(
            PermissionStatusItem(
                id = "dnd",
                label = "DND Access (Zero-Ding & Quiet Mode)",
                granted = nm.isNotificationPolicyAccessGranted,
                openSettingsAction = { ctx ->
                    ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            )
        )
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        list.add(
            PermissionStatusItem(
                id = "battery",
                label = "Battery Unrestricted (No Doze Kill)",
                granted = pm.isIgnoringBatteryOptimizations(context.packageName),
                openSettingsAction = { ctx ->
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.onFailure {
                        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            list.add(
                PermissionStatusItem(
                    id = "install_apk",
                    label = "Install Unknown Apps (Self-Update)",
                    granted = context.packageManager.canRequestPackageInstalls(),
                    openSettingsAction = { ctx ->
                        ctx.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                )
            )
        }
        return list
    }

    private fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun openAppDetailsForRestrictedSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
