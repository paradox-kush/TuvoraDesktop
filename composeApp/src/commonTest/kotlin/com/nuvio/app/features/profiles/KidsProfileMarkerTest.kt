package com.nuvio.app.features.profiles

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Kids profile marker (owner decision 2026-12-06, design D52). The backend changes `is_kids` only
 * when the key is present in a `sync_push_profiles` entry, so a payload that drops it silently keeps
 * a stale flag. These pin the decode, the wire payload and every rebuild path that could drop it.
 */
class KidsProfileMarkerTest {

    // Same decoder settings as ProfileRepository (sync_pull_profiles rows and the on-disk cache).
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun pullRow(extra: String) =
        """{"id":"p","user_id":"u","profile_index":2,"name":"Sam"$extra}"""

    private fun entries(payloads: List<ProfilePushPayload>): List<JsonObject> =
        encodeProfilePushPayloads(payloads).jsonArray.map { it.jsonObject }

    @Test
    fun `pull row with is_kids true decodes as a kids profile`() {
        val profile = json.decodeFromString<NuvioProfile>(pullRow(""","is_kids":true"""))
        assertTrue(profile.isKids, "is_kids true must decode onto NuvioProfile.isKids")
    }

    @Test
    fun `pull row without is_kids decodes as an adult profile`() {
        val profile = json.decodeFromString<NuvioProfile>(pullRow(""))
        assertFalse(profile.isKids, "an older backend row without is_kids must decode as adult")
    }

    @Test
    fun `cached profile round trip keeps is_kids`() {
        val cached = json.encodeToString(NuvioProfile.serializer(), NuvioProfile(profileIndex = 3, isKids = true))
        val restored = json.decodeFromString<NuvioProfile>(cached)
        assertTrue(restored.isKids, "the on-disk profile cache must not drop is_kids")
    }

    @Test
    fun `push payload carries is_kids true`() {
        val entry = entries(listOf(NuvioProfile(profileIndex = 2, name = "Kid", isKids = true).toPushPayload())).single()
        assertEquals(JsonPrimitive(true), entry["is_kids"], "push entry must send is_kids true")
    }

    @Test
    fun `push payload carries is_kids false explicitly`() {
        val entry = entries(listOf(NuvioProfile(profileIndex = 1, name = "Adult", isKids = false).toPushPayload())).single()
        assertEquals(JsonPrimitive(false), entry["is_kids"], "push entry must send is_kids false and not omit it")
    }

    @Test
    fun `push payload sends is_kids even with a default-dropping encoder`() {
        // Guards the "no default on ProfilePushPayload.isKids" decision: a plain Json (encodeDefaults
        // off) would silently omit the key if someone added `= false`.
        val plain = Json.encodeToJsonElement(ProfilePushPayload.serializer(), NuvioProfile(isKids = false).toPushPayload())
        assertTrue("is_kids" in plain.jsonObject, "is_kids must be encoded regardless of encodeDefaults")
    }

    @Test
    fun `whole account push keeps each profile own flag`() {
        val profiles = listOf(
            NuvioProfile(profileIndex = 1, name = "Adult", isKids = false),
            NuvioProfile(profileIndex = 2, name = "Kid", isKids = true),
        )
        val sent = entries(profiles.map { it.toPushPayload() }).map { it["is_kids"]!!.let { v -> (v as JsonPrimitive).boolean } }
        assertEquals(listOf(false, true), sent, "rebuilding the account's payload must not drop or reset is_kids")
    }

    @Test
    fun `local only apply keeps is_kids`() {
        val local = NuvioProfile(profileIndex = 2, isKids = true).toPushPayload().toLocalProfile(userId = "")
        assertTrue(local.isKids, "signed-out apply must keep is_kids")
    }

    @Test
    fun `adult active profile can change the kids flag`() {
        assertTrue(KidsProfilePolicy.canChangeKidsFlag(NuvioProfile(isKids = false)), "adult profile may change it")
    }

    @Test
    fun `kids active profile cannot change the kids flag`() {
        assertFalse(KidsProfilePolicy.canChangeKidsFlag(NuvioProfile(isKids = true)), "kids profile must not change it")
    }

    @Test
    fun `no active profile can change the kids flag`() {
        assertTrue(KidsProfilePolicy.canChangeKidsFlag(null), "first profile setup has no active profile")
    }

    @Test
    fun `kids active profile keeps the current flag when saving`() {
        val kid = NuvioProfile(isKids = true)
        assertEquals(true, KidsProfilePolicy.kidsFlagToSave(kid, current = true, requested = false), "kid cannot unset it")
        assertEquals(false, KidsProfilePolicy.kidsFlagToSave(kid, current = false, requested = true), "kid cannot set it")
    }

    @Test
    fun `adult active profile saves the requested flag`() {
        val adult = NuvioProfile(isKids = false)
        assertEquals(true, KidsProfilePolicy.kidsFlagToSave(adult, current = false, requested = true), "adult can set it")
        assertEquals(false, KidsProfilePolicy.kidsFlagToSave(adult, current = true, requested = false), "adult can unset it")
    }

    // Picker context: the editor is opened from "Who's watching?", so editorActiveProfile is null even
    // though the repository's last-active profile was a kid. Red against the first commit, which
    // gated the save on ProfileRepository's last-active profile.
    private val adult = NuvioProfile(profileIndex = 1, name = "Parent", isKids = false)
    private val kid = NuvioProfile(profileIndex = 2, name = "Kid", isKids = true)

    private fun editOf(profile: NuvioProfile, isKids: Boolean) = profile.toPushPayload().copy(isKids = isKids)

    private fun savedFlag(payloads: List<ProfilePushPayload>, index: Int) =
        payloads.single { it.profileIndex == index }.isKids

    @Test
    fun `save from the picker after a kids profile was last active applies the requested flag`() {
        val payloads = ProfileSavePayloads.forUpdate(
            existing = listOf(adult, kid),
            edited = editOf(kid, isKids = false),
            editorActiveProfile = null,
        )
        assertEquals(false, savedFlag(payloads, 2), "a parent at the picker must be able to clear the kids flag")
    }

    @Test
    fun `create from the picker after a kids profile was last active applies the requested flag`() {
        val payloads = ProfileSavePayloads.forCreate(
            existing = listOf(adult, kid),
            newProfile = NuvioProfile(profileIndex = 3, name = "New").toPushPayload().copy(isKids = true),
            editorActiveProfile = null,
        )
        assertEquals(true, savedFlag(payloads, 3), "a parent at the picker must be able to create a kids profile")
    }

    @Test
    fun `save with a kids active profile keeps the stored flag`() {
        val payloads = ProfileSavePayloads.forUpdate(
            existing = listOf(adult, kid),
            edited = editOf(kid, isKids = false),
            editorActiveProfile = kid,
        )
        assertEquals(true, savedFlag(payloads, 2), "a kids session must not clear its own flag")
    }

    @Test
    fun `save carries the other profiles flags unchanged`() {
        val payloads = ProfileSavePayloads.forUpdate(
            existing = listOf(adult, kid),
            edited = editOf(adult, isKids = false).copy(name = "Renamed"),
            editorActiveProfile = null,
        )
        assertEquals(true, savedFlag(payloads, 2), "editing one profile must not drop another profile is_kids")
        assertEquals("Renamed", payloads.single { it.profileIndex == 1 }.name, "the edit itself is applied")
    }
}
