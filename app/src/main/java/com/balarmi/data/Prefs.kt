package com.balarmi.data

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import android.provider.Settings
import com.balarmi.core.Engine
import com.balarmi.core.Phase
import com.balarmi.core.State

/**
 * Settings, plus what was going on when the app last ran. Both are kept in storage that can be read
 * before the first unlock, so a charge is still watched after the phone restarts itself overnight.
 */
class Prefs(private val context: Context) {

    /** Backed up, and copied to a new phone. */
    private val user: SharedPreferences

    /** Only makes sense on this phone. */
    private val phone: SharedPreferences

    init {
        val box = context.createDeviceProtectedStorageContext()
        // Version 2 kept its settings in the normal storage.
        if (context.getSystemService(UserManager::class.java).isUserUnlocked) {
            box.moveSharedPreferencesFrom(context, USER_FILE)
        }
        user = box.getSharedPreferences(USER_FILE, Context.MODE_PRIVATE)
        phone = box.getSharedPreferences("phone", Context.MODE_PRIVATE)
        user.getString(OLD_SOUND, null)?.let {
            sound = it
            user.edit().remove(OLD_SOUND).apply()
        }
    }

    /** False until the app has been opened once, so nothing starts before the person expects it. */
    val decided: Boolean get() = phone.contains("on")

    var on: Boolean
        get() = phone.getBoolean("on", false)
        set(value) = phone.edit().putBoolean("on", value).apply()

    var target: Int
        get() = user.getInt("threshold", Engine.DEFAULT_TARGET)
            .coerceIn(Engine.MIN_TARGET, Engine.MAX_TARGET)
        set(value) = user.edit().putInt("threshold", value).apply()

    var vibrate: Boolean
        get() = user.getBoolean("vibrate", true)
        set(value) = user.edit().putBoolean("vibrate", value).apply()

    /** The chosen sound, or null for the phone's own alarm sound. */
    var sound: String?
        get() = phone.getString("sound", null)
        set(value) = phone.edit().putString("sound", value).remove("sound_name").apply()

    /** Looked up once, because asking the phone for it is slow. */
    var soundName: String?
        get() = phone.getString("sound_name", null)
        set(value) = phone.edit().putString("sound_name", value).apply()

    /** Names of the problems the person doesn't want to hear about. */
    var skipped: Set<String>
        get() = phone.getStringSet("skipped", null).orEmpty()
        set(value) = phone.edit().putStringSet("skipped", value).apply()

    var askedNotifications: Boolean
        get() = phone.getBoolean("asked_notifications", false)
        set(value) = phone.edit().putBoolean("asked_notifications", value).apply()

    fun save(s: State) = phone.edit()
        .putInt("boot", bootCount())
        .putString("phase", s.phase.name)
        .putInt("level", s.level)
        .putBoolean("plugged", s.plugged)
        .putInt("rings", s.rings)
        .putBoolean("unanswered", s.unanswered)
        .putInt("reached_level", s.reachedLevel)
        .putLong("reached_at", s.reachedAt)
        .putLong("due_at", s.dueAt)
        .putLong("idle_since", s.idleSince)
        .putBoolean("held", s.held)
        .putLong("unplugged_at", s.unpluggedAt)
        .putString("before", s.before.name)
        .putLong("before_due", s.beforeDue)
        .apply()

    fun load(): State {
        if (!on) return State(Phase.OFF, target)
        val s = State(
            phase = phase("phase"),
            target = target,
            level = phone.getInt("level", -1),
            plugged = phone.getBoolean("plugged", false),
            rings = phone.getInt("rings", 0),
            unanswered = phone.getBoolean("unanswered", false),
            reachedLevel = phone.getInt("reached_level", 0),
            reachedAt = phone.getLong("reached_at", 0),
            dueAt = phone.getLong("due_at", 0),
            idleSince = phone.getLong("idle_since", 0),
            held = phone.getBoolean("held", false),
            unpluggedAt = phone.getLong("unplugged_at", 0),
            before = phase("before"),
            beforeDue = phone.getLong("before_due", 0),
        )
        return if (phone.getInt("boot", -1) == bootCount()) s else Engine.reboot(s)
    }

    private fun phase(key: String): Phase {
        val name = phone.getString(key, null)
        return Phase.entries.firstOrNull { it.name == name && it != Phase.OFF } ?: Phase.READY
    }

    private fun bootCount() =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private companion object {
        const val USER_FILE = "balarmi"
        const val OLD_SOUND = "ringtone_uri"
    }
}
