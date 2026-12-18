// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.SharedPreferences
import com.hongguotv.core.PersistedPlaybackIdentity
import com.hongguotv.core.PlaybackIdentityStore

/** Keeps the TV's own freshly registered playback identity across cold starts. */
class PreferencesPlaybackIdentityStore(private val prefs: SharedPreferences) : PlaybackIdentityStore {
    override fun load(): PersistedPlaybackIdentity? =
        prefs.getString(KEY, null)?.let(PersistedPlaybackIdentity::fromJson)

    override fun save(identity: PersistedPlaybackIdentity?) = prefs.edit().apply {
        if (identity == null) remove(KEY) else putString(KEY, identity.toJson())
    }.apply()

    private companion object { const val KEY = "playback-identity" }
}
