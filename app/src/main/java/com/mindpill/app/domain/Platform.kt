package com.mindpill.app.domain

/** Short-video surfaces MindPill tracks. */
enum class Platform(val packageName: String, val displayName: String, val surfaceName: String) {
    INSTAGRAM("com.instagram.android", "Instagram", "Reels"),
    YOUTUBE("com.google.android.youtube", "YouTube", "Shorts");

    /** "Instagram Reels" / "YouTube Shorts". */
    val feedName: String get() = "$displayName $surfaceName"

    companion object {
        fun fromPackage(pkg: String?): Platform? = entries.firstOrNull { it.packageName == pkg }
        fun fromKey(key: String?): Platform? = entries.firstOrNull { it.name == key }
    }
}
