/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.constants

import androidx.datastore.preferences.core.booleanPreferencesKey

/** The lyrics screen as an always-on display: black, dimmed, shifting, kept awake while music plays. */
val LockScreenLyricsAodKey = booleanPreferencesKey("lockScreenLyricsAod")

/** Master switch: off keeps every song in its own script, whatever the per-language and per-song switches say. */
val LyricsRomanizeEnabledKey = booleanPreferencesKey("lyricsRomanizeEnabled")

// Built from the aod-style-lyrics branch.
