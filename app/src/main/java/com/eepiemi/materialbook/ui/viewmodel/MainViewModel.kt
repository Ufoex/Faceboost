package com.eepiemi.materialbook.ui.viewmodel

import com.astryx.book.utils.pageScript
import android.content.res.Resources
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import com.eepiemi.materialbook.R
import com.astryx.book.utils.Script
import com.astryx.book.utils.bundledScripts


class MainViewModel(
    resources: Resources,
    settings: SettingsViewModel
): ViewModel() {

    private val _themeColor = mutableStateOf(Color.Transparent)
    val themeColor: State<Color> = _themeColor

    private val _scripts = mutableStateOf<String?>(null)
    val scripts: State<String?> = _scripts

    init {
        loadScripts(
            resources,
            settings
        )
    }

    fun setThemeColor(color: Color) {
        _themeColor.value = color
    }

    private fun loadScripts(
        resources: Resources,
        settings: SettingsViewModel
    ) {
        val scripts = listOf(
            Script(true, R.raw.scripts), // always apply
            Script(true, R.raw.memory_photos),
            Script(true, R.raw.open_new_post),
            Script(true, R.raw.edit_post_photos),
            Script(true, R.raw.empty_badges),
            Script(true, R.raw.tab_bar_copy),
            Script(true, R.raw.story_reply),
            // Before reel_comments_audio.js, which uses it, as does the lock-screen hand-back.
            Script(true, R.raw.video_catch_up),
            Script(true, R.raw.reel_comments_audio),
            // Before text_wrap.js and copy_post_text.js, which use it.
            Script(true, R.raw.server_lines),
            Script(true, R.raw.copy_post_text),
            Script(settings.messagesDesktop.value, R.raw.messages_tab),
            Script(settings.removeAds.value, R.raw.adblock),
            // Before download_content.js and copy_to_clipboard.js, which use it.
            Script(settings.enableDownloadContent.value || settings.enableCopyToClipboard.value, R.raw.media_viewer),
            Script(settings.enableDownloadContent.value, R.raw.download_content),
            Script(settings.enableCopyToClipboard.value, R.raw.copy_to_clipboard),
            Script(settings.stickyNavbar.value, R.raw.sticky_navbar),
            Script(settings.reelControls.value, R.raw.reel_controls),
            Script(settings.reelControls.value && settings.reelGestures.value, R.raw.reel_gestures),
            Script(settings.reelControls.value, R.raw.reel_transition),
            Script(settings.reelBackgroundAudio.value, R.raw.reel_bg_audio),
            Script(settings.autoScrollReels.value, R.raw.autoscroll_reels),
            // Needs the bars pinned by the sticky navbar script.
            Script(settings.stickyNavbar.value && settings.collapsingToolbar.value, R.raw.collapsing_toolbar),
            Script(!settings.pinchToZoom.value, R.raw.pinch_to_zoom),
            Script(settings.pinchToZoom.value && settings.textWrapOnZoom.value, R.raw.text_wrap),
            Script(settings.materialYou.value, R.raw.material_you),
            Script(settings.amoledBlack.value, R.raw.amoled_black),
            Script(settings.hideSuggested.value, R.raw.hide_suggested),
            Script(settings.hideReels.value, R.raw.hide_reels),
            Script(settings.hideStories.value, R.raw.hide_stories),
            Script(settings.hidePeopleYouMayKnow.value, R.raw.hide_pymk),
            Script(settings.hideGroups.value, R.raw.hide_groups),
            Script(settings.hideAiPosts.value, R.raw.hide_ai_content)
            // pip_video_detector.js deliberately NOT included here - it's core
            // PiP infrastructure, not a cosmetic feature, and needs to run as
            // early as possible, so MaterialbookWV.kt evaluates it on its own
            // rather than as part of this combined blob.
        )

        val cfg = "window.__mbReel={rate:${settings.reelHoldRate.value},skip:${settings.reelSkipSeconds.value},fit:${settings.reelFit.value && settings.reelControls.value}};\n"
        _scripts.value = cfg + bundledScripts(scripts + debugRecorder(resources)) { resId ->
            resources.pageScript(resId)
        }
    }

    fun refresh(
        resources: Resources,
        settings: SettingsViewModel
    ) {
        clearScripts()
        loadScripts(resources, settings)
    }

    private fun clearScripts() {
        _scripts.value = null
    }

    // Only debug builds have src/debug/res/raw/debug_recorder.js (gestures, scroll and reel state to logcat);
    // in release the resource does not exist, so nothing is added.
    private fun debugRecorder(resources: Resources): List<Script> {
        val id = resources.getIdentifier("debug_recorder", "raw", resources.getResourcePackageName(R.raw.scripts))
        return if (id != 0) listOf(Script(true, id)) else emptyList()
    }
}
