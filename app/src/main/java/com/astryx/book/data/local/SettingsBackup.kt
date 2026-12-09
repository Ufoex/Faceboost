package com.astryx.book.data.local
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.astryx.book.ui.components.settings.PIP_RATIO_PRESETS
import com.astryx.book.utils.AppLock
import com.astryx.book.utils.KeepScreenOn
import com.astryx.book.utils.TextZoom
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.AMOLED_BLACK
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.APP_LOCK
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.APP_LOCK_ON_SCREEN_OFF
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.AUTO_SCROLL_REELS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.AUTO_UPDATE_CHECK
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.BRAVE_BLOCK_LIST
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.COLLAPSING_TOOLBAR
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.DESKTOP_ORIENTATION
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_AI_POSTS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_NAV_BAR
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.REEL_BACKGROUND_AUDIO
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.REEL_CONTROLS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.REEL_FIT
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.REEL_GESTURES
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.BLOCK_SCREENSHOTS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.CLEAR_CACHE_ON_LEAVE
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.DESKTOP_LAYOUT
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.ENABLE_COPY_TO_CLIPBOARD
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.ENABLE_DOWNLOAD_CONTENT
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.FACEBOOK_NOTIFICATIONS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.FACEBOOK_NOTIFICATION_TEXT
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_GROUPS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_PEOPLE_YOU_MAY_KNOW
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_REELS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_STORIES
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.HIDE_SUGGESTED
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.IMMERSIVE_MODE
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.KEEP_SCREEN_ON
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.MATERIAL_YOU
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.MESSAGES_DESKTOP
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.NATIVE_SHARE
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.OPEN_LINKS_IN_APP
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.PINCH_TO_ZOOM
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.PIP_ENABLED
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.PIP_LOCKSCREEN_AUDIO
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.PIP_PORTRAIT_RATIO
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.REMOVE_ADS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.START_ON_FEEDS
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.STICKY_NAVBAR
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.TEXT_WRAP_ON_ZOOM
import com.eepiemi.materialbook.data.local.SettingsDataStore.Companion.TEXT_ZOOM
import org.json.JSONObject

/**
 * Settings export and import (Settings → Export / Import settings): a small JSON file,
 *
 *     {"format": "astryxbook-settings", "version": 1, "settings": {"remove_ads": true, …}}
 *
 * Only the keys listed here travel, each with its type: an imported value of the wrong type
 * is skipped, never stored (reading it back would crash the app on every launch), and so is a
 * choice setting's value that isn't one of its choices. Developer
 * options and WebView debugging are left out on purpose, so a shared file can't turn on
 * remote debugging; the legacy migration flag is internal. A new setting must be added to
 * one of these lists or to [NOT_EXPORTED] (SettingsBackupTest checks).
 */
val EXPORTED_BOOLEAN_SETTINGS: List<Preferences.Key<Boolean>> = listOf(
    REMOVE_ADS, ENABLE_DOWNLOAD_CONTENT, ENABLE_COPY_TO_CLIPBOARD, DESKTOP_LAYOUT,
    IMMERSIVE_MODE, STICKY_NAVBAR, PINCH_TO_ZOOM, MATERIAL_YOU, AMOLED_BLACK,
    HIDE_SUGGESTED, HIDE_REELS, HIDE_STORIES, HIDE_PEOPLE_YOU_MAY_KNOW, HIDE_GROUPS,
    MESSAGES_DESKTOP, NATIVE_SHARE, PIP_ENABLED, PIP_LOCKSCREEN_AUDIO, OPEN_LINKS_IN_APP, TEXT_WRAP_ON_ZOOM,
    START_ON_FEEDS, APP_LOCK_ON_SCREEN_OFF, BLOCK_SCREENSHOTS, CLEAR_CACHE_ON_LEAVE,
    FACEBOOK_NOTIFICATIONS, FACEBOOK_NOTIFICATION_TEXT,
    // Faceboost's own.
    HIDE_NAV_BAR, AUTO_SCROLL_REELS, REEL_BACKGROUND_AUDIO, AUTO_UPDATE_CHECK, REEL_CONTROLS,
    REEL_GESTURES, REEL_FIT, COLLAPSING_TOOLBAR, HIDE_AI_POSTS, BRAVE_BLOCK_LIST,
)

// The choice settings that travel, each with the values it takes: an imported value that isn't
// one of them is skipped. A PiP shape Android refuses ("1:50") left PiP never opening, with
// nothing in Settings to show why. App lock travels too: on a device without a screen lock it
// simply stays off (canUseAppLock).
val EXPORTED_STRING_CHOICES: Map<Preferences.Key<String>, List<String>> = mapOf(
    PIP_PORTRAIT_RATIO to PIP_RATIO_PRESETS,
    KEEP_SCREEN_ON to KeepScreenOn.ALL,
    TEXT_ZOOM to TextZoom.ALL,
    APP_LOCK to AppLock.ALL,
    DESKTOP_ORIENTATION to listOf("portrait", "landscape", "auto"),
)

val EXPORTED_STRING_SETTINGS: List<Preferences.Key<String>> = EXPORTED_STRING_CHOICES.keys.toList()

/** Settings that never travel: see above. */
val NOT_EXPORTED = setOf("developer_options", "webview_debugging", "is_revert_desktop",
    // Faceboost: tied to one phone (the chosen Messenger app, the one-time prompt flag) or not a
    // boolean/string (the reel hold rate and skip seconds).
    "messenger_package", "notifications_asked", "open_links_in_tab")

const val SETTINGS_FILE_FORMAT = "astryxbook-settings"
const val SETTINGS_FILE_VERSION = 1

/** The settings that are set (defaults aren't written), as an export file. */
fun exportSettingsJson(prefs: Preferences): String {
    val settings = JSONObject()
    EXPORTED_BOOLEAN_SETTINGS.forEach { key -> prefs[key]?.let { settings.put(key.name, it) } }
    EXPORTED_STRING_SETTINGS.forEach { key -> prefs[key]?.let { settings.put(key.name, it) } }
    return JSONObject()
        .put("format", SETTINGS_FILE_FORMAT)
        .put("version", SETTINGS_FILE_VERSION)
        .put("settings", settings)
        .toString(2)
}

/**
 * Applies an export file to [prefs]: every known setting it holds with the right type.
 * Returns how many were applied. Throws IllegalArgumentException for a file that isn't a
 * settings file (or is from a newer, incompatible version).
 */
fun importSettingsJson(json: String, prefs: MutablePreferences): Int {
    val root = runCatching { JSONObject(json) }.getOrNull()
    require(root != null && root.optString("format") == SETTINGS_FILE_FORMAT) { "Not an Astryxbook settings file" }
    require(root.optInt("version", -1) == SETTINGS_FILE_VERSION) { "Unsupported settings file version" }
    val settings = root.optJSONObject("settings") ?: throw IllegalArgumentException("No settings in the file")
    var applied = 0
    EXPORTED_BOOLEAN_SETTINGS.forEach { key ->
        (settings.opt(key.name) as? Boolean)?.let { prefs[key] = it; applied++ }
    }
    EXPORTED_STRING_CHOICES.forEach { (key, choices) ->
        (settings.opt(key.name) as? String)?.takeIf { it in choices }?.let { prefs[key] = it; applied++ }
    }
    return applied
}
