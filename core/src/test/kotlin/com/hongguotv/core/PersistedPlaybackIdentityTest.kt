// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PersistedPlaybackIdentityTest {
    private val identity = PersistedPlaybackIdentity(
        deviceId = "2609576847407623",
        installId = "1861888012245579",
        cdid = "ca0228d7-e64a-4cba-8c7c-fd6099913029",
        deviceToken = "token",
        klinkEgdi = "egdi",
        openudid = "open",
        ttreq = "treq",
        storeRegion = "cn",
        profileTag = "red-74932",
        savedAt = 1_796_294_962_000L,
    )

    @Test fun roundTripWritesAndVerifiesChecksum() {
        val json = JSONObject(identity.toJson())
        assertEquals(64, json.getString("checksum").length)
        val restored = PersistedPlaybackIdentity.fromJson(json.toString())
        assertNotNull(restored)
        assertEquals(identity.deviceId, restored!!.deviceId)
        assertEquals(identity.installId, restored.installId)
        assertEquals(identity.computeChecksum(), restored.checksum)
    }

    @Test fun legacyRecordWithoutChecksumIsUpgraded() {
        val legacy = JSONObject(identity.toJson()).apply { remove("checksum") }.toString()
        val restored = PersistedPlaybackIdentity.fromJson(legacy)
        assertNotNull(restored)
        assertEquals(identity.computeChecksum(), restored!!.checksum)
    }

    @Test fun tamperedOrCorruptedRecordIsRejected() {
        val tampered = JSONObject(identity.toJson()).apply { put("device_token", "other") }.toString()
        assertNull(PersistedPlaybackIdentity.fromJson(tampered))
        val malformed = JSONObject(identity.toJson()).apply { put("checksum", "zz") }.toString()
        assertNull(PersistedPlaybackIdentity.fromJson(malformed))
    }

    @Test fun invalidIdsAndControlCharactersAreRejected() {
        val badId = JSONObject(identity.toJson()).apply { put("device_id", "0") }.toString()
        assertNull(PersistedPlaybackIdentity.fromJson(badId))
        val control = JSONObject(identity.toJson()).apply { put("device_token", "a\u0001b") }.toString()
        assertNull(PersistedPlaybackIdentity.fromJson(control))
    }
}
