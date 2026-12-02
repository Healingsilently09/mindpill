package com.mindpill.app.service

import com.mindpill.app.domain.Platform

/** View ids used to recognise Reels/Shorts players and browser address bars. */
object SurfaceIds {

    private val reelContainers: Map<Platform, List<String>> = mapOf(
        Platform.INSTAGRAM to listOf(
            "clips_viewer_view_pager",
            "clips_viewer_container",
            "clips_video_container",
            "clips_media_component",
            "clips_ufi_component",
        ),
        Platform.YOUTUBE to listOf(
            "reel_recycler",
            "reel_player_page_container",
            "reel_watch_player",
            "reel_time_bar",
            "shorts_container",
        ),
    )

    private val reelPagers: Map<Platform, List<String>> = mapOf(
        Platform.INSTAGRAM to listOf("clips_viewer_view_pager", "clips_viewer_container"),
        // reel_player_underlay: the current Shorts player (2025-26), which reports no positions.
        Platform.YOUTUBE to listOf("reel_recycler", "reel_player_page_container", "reel_player_underlay"),
    )

    /** YouTube's regular (long-form) player. Shorts use the reel_* ids above, which never match these. */
    private val youtubeLongPlayers = listOf(
        "watch_player", "player_fragment_container", "player_view",
        // Names used by newer YouTube versions for the watch-page player.
        "watch_player_container", "player_container", "watch_while_player", "inline_player_container_fullscreen",
    )

    fun longVideoPlayerIds(): List<String> = youtubeLongPlayers.map { "${Platform.YOUTUBE.packageName}:id/$it" }

    /** The video player views of Reels / Shorts (YouTube's is shared by all Shorts, beside the pager). */
    private val reelPlayers: Map<Platform, List<String>> = mapOf(
        // Not clips_media_component: Instagram uses it for photo posts too.
        Platform.INSTAGRAM to listOf("clips_video_container"),
        Platform.YOUTUBE to listOf("reel_watch_player"),
    )

    fun playerIds(platform: Platform): List<String> = reelPlayers.getValue(platform).map { "${platform.packageName}:id/$it" }

    /**
     * The view that holds one Short/Reel page (its video plus its overlay: channel, caption,
     * buttons), most specific first. Reading texts only inside it keeps toolbars, comment sheets
     * and the neighbouring prefetched page out of the Short's identity.
     */
    private val reelPages: Map<Platform, List<String>> = mapOf(
        Platform.INSTAGRAM to listOf("clips_viewer_container", "clips_viewer_view_pager"),
        Platform.YOUTUBE to listOf("reel_player_page_container", "reel_recycler", "shorts_container"),
    )

    fun pageIds(platform: Platform): List<String> = reelPages.getValue(platform).map { "${platform.packageName}:id/$it" }

    fun containerIds(platform: Platform): List<String> =
        reelContainers.getValue(platform).map { "${platform.packageName}:id/$it" }

    fun isReelPager(platform: Platform, viewId: String?): Boolean {
        if (viewId == null) return false
        val local = viewId.substringAfter(":id/")
        return local in reelPagers.getValue(platform)
    }

    /** Address-bar view ids of popular browsers. */
    val browserUrlBars: Map<String, List<String>> = mapOf(
        "com.android.chrome" to listOf("url_bar", "search_box_text"),
        "com.chrome.beta" to listOf("url_bar"),
        "com.chrome.dev" to listOf("url_bar"),
        "com.microsoft.emmx" to listOf("url_bar"),
        "com.brave.browser" to listOf("url_bar"),
        "com.sec.android.app.sbrowser" to listOf("location_bar_edit_text", "url_bar_text"),
        "org.mozilla.firefox" to listOf("mozac_browser_toolbar_url_view", "url_bar_title"),
        "org.mozilla.focus" to listOf("display_url", "mozac_browser_toolbar_url_view"),
        "com.opera.browser" to listOf("url_field"),
        "com.opera.mini.native" to listOf("url_field"),
        "com.duckduckgo.mobile.android" to listOf("omnibarTextInput"),
        "com.vivaldi.browser" to listOf("url_bar"),
        "com.kiwibrowser.browser" to listOf("url_bar"),
        "com.mi.globalbrowser" to listOf("url"),
        "com.UCMobile.intl" to listOf("titlebar_text"),
    )

    fun urlBarIds(pkg: String): List<String> = browserUrlBars[pkg].orEmpty().map { "$pkg:id/$it" }
}
