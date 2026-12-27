package com.balarmi.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.balarmi.R
import com.balarmi.alarm.Ringer
import com.balarmi.app
import com.balarmi.watch.Notes

/**
 * Something on this phone that could keep the alarm from working, most important first. Only the
 * first is shown. [skip] is the label of the button that hides it for good, or 0 without one.
 */
enum class Problem(val text: Int, val button: Int, val skip: Int = 0) {
    SILENCED(R.string.fix_silenced, R.string.open_settings),
    VOLUME(R.string.fix_volume, R.string.turn_up),
    RESTRICTED(R.string.fix_restricted, R.string.open_settings),
    NOTIFICATIONS(R.string.fix_notifications, R.string.allow, R.string.skip),
    BATTERY(R.string.fix_battery, R.string.allow, R.string.skip),
    FULL_SCREEN(R.string.fix_full_screen, R.string.open_settings, R.string.skip),
    EXACT_ALARMS(R.string.fix_exact_alarms, R.string.open_settings, R.string.skip),

    /** Android can't tell whether this one is solved, so the person says so. */
    BRAND(R.string.fix_brand, R.string.open_settings, R.string.done);

    /** Solves it, or opens the dialog or settings screen that does. */
    fun fix(activity: Activity) {
        val us = Uri.fromParts("package", activity.packageName, null)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, us)
        val screens = when (this) {
            VOLUME -> {
                if (turnUp(activity)) return
                listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
            }
            SILENCED -> listOf(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS))
            NOTIFICATIONS -> {
                if (askForNotifications(activity)) return
                listOf(notificationSettings(activity))
            }
            RESTRICTED -> emptyList()
            BATTERY -> listOf(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, us),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            )
            FULL_SCREEN -> listOf(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, us))
            EXACT_ALARMS -> listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, us))
            BRAND -> STRICT[brand()].orEmpty().map {
                Intent().setComponent(ComponentName.unflattenFromString(it))
            }
        }
        for (screen in screens + details) {
            try {
                return activity.startActivity(screen)
            } catch (e: RuntimeException) {
                // This phone doesn't have that screen, or doesn't let apps open it.
            }
        }
    }

    private fun applies(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return when (this) {
            SILENCED -> Ringer.isSilenced(context)
            VOLUME -> Ringer.isMuted(context)
            RESTRICTED -> Build.VERSION.SDK_INT >= 28 &&
                context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
            NOTIFICATIONS -> !notifications.areNotificationsEnabled() ||
                notifications.getNotificationChannel(Notes.ALARM_CHANNEL).importance <
                NotificationManager.IMPORTANCE_HIGH
            BATTERY -> !context.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(context.packageName)
            FULL_SCREEN -> Build.VERSION.SDK_INT >= 34 && !notifications.canUseFullScreenIntent()
            EXACT_ALARMS -> Build.VERSION.SDK_INT >= 31 &&
                !context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            BRAND -> brand() in STRICT
        }
    }

    companion object {
        fun find(context: Context): Problem? {
            val skipped = context.app.prefs.skipped
            return entries.firstOrNull { it.name !in skipped && it.applies(context) }
        }

        private fun brand() = Build.MANUFACTURER.lowercase()

        /** Returns false if something else, such as Do Not Disturb, is holding it down. */
        private fun turnUp(context: Context): Boolean {
            val audio = context.getSystemService(AudioManager::class.java)
            val loud = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 3 / 4
            try {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, loud, AudioManager.FLAG_SHOW_UI)
            } catch (e: SecurityException) {
                return false
            }
            return !Ringer.isMuted(context)
        }

        /** Returns false if Android won't show the question any more. */
        private fun askForNotifications(activity: Activity): Boolean {
            if (Build.VERSION.SDK_INT < 33) return false
            val permission = Manifest.permission.POST_NOTIFICATIONS
            val allowed = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            val prefs = activity.app.prefs
            val canAsk = !prefs.askedNotifications ||
                activity.shouldShowRequestPermissionRationale(permission)
            if (allowed || !canAsk) return false
            prefs.askedNotifications = true
            activity.requestPermissions(arrayOf(permission), 0)
            return true
        }

        private fun notificationSettings(context: Context): Intent {
            val allowed = context.getSystemService(NotificationManager::class.java)
                .areNotificationsEnabled()
            val screen = if (allowed) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Notes.ALARM_CHANNEL)
            } else {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
            return screen.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

        private val HUAWEI = listOf(
            "com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager/.optimize.process.ProtectActivity",
        )
        private val OPPO = listOf(
            "com.coloros.safecenter/.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter/.startupapp.StartupAppListActivity",
            "com.oppo.safe/.permission.startup.StartupAppListActivity",
        )

        /**
         * Phone makers known to close apps to save battery, and the screens where that is turned
         * off. None of these are official, so the app's own settings page is the last resort.
         * Sources: dontkillmyapp.com and github.com/judemanutd/AutoStarter.
         */
        private val STRICT = mapOf(
            "xiaomi" to listOf(
                "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            "huawei" to HUAWEI,
            "honor" to HUAWEI,
            "oppo" to OPPO,
            "realme" to OPPO,
            "oneplus" to OPPO + "com.oneplus.security/.chainlaunch.view.ChainLaunchAppListActivity",
            "vivo" to listOf(
                "com.vivo.permissionmanager/.activity.BgStartUpManagerActivity",
                "com.iqoo.secure/.ui.phoneoptimize.AddWhiteListActivity",
                "com.iqoo.secure/.ui.phoneoptimize.BgStartUpManager",
            ),
            "samsung" to listOf(
                "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
                "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity",
            ),
            "asus" to listOf(
                "com.asus.mobilemanager/.autostart.AutoStartActivity",
                "com.asus.mobilemanager/.powersaver.PowerSaverSettings",
            ),
            "meizu" to listOf("com.meizu.safe/.permission.SmartBGActivity"),
            "tecno" to emptyList(),
            "infinix" to emptyList(),
            "itel" to emptyList(),
        )
    }
}
