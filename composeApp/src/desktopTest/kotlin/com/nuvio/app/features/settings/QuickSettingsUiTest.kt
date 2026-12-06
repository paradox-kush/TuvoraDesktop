package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.mdblist.MdbListSettings
import com.nuvio.app.features.iptv.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class QuickSettingsUiTest {
    @Test fun configuredDisabledRatingsExplainHowToEnableThem() = runComposeUiTest {
        setContent { NuvioTheme { LazyColumn {
            mdbListSettingsContent(false, MdbListSettings(apiKey = "synthetic-test-key"))
        } } }
        onNodeWithText("Ratings are off. Turn on Enable MDBList Ratings to show them.").assertExists()
    }

    @Test fun freshStalkerFormStartsWithAdvancedCollapsed() = runComposeUiTest {
        val account = XtreamAccount(id = "synthetic-fresh", name = "Portal", baseUrl = "http://portal.example.test",
            username = "", password = "", sourceType = SOURCE_TYPE_STALKER, macAddress = "00:1A:79:AB:CD:EF")
        try {
            XtreamRepository.installAccountsForTest(listOf(account))
            XtreamAddPage.openEdit(account.id)
            setContent {
                val state by XtreamRepository.uiState.collectAsState()
                NuvioTheme { LazyColumn { xtreamAddPlaylistContent(false, state, { }) } }
            }
            onNodeWithText("Serial number (optional)").assertDoesNotExist()
            onNodeWithText("Advanced").performScrollTo().performClick()
            onNodeWithText("Serial number (optional)").performScrollTo().assertExists()
        } finally {
            XtreamAddPage.openAdd()
            XtreamRepository.clearLocalState()
        }
    }

    @Test fun collapsedStalkerFieldsKeepSavedIdentity() = runComposeUiTest {
        val account = XtreamAccount(id = "synthetic-stalker", name = "Portal", baseUrl = "http://portal.example.test",
            username = "", password = "", sourceType = SOURCE_TYPE_STALKER,
            macAddress = "00:1A:79:AB:CD:EF", deviceId = "existing-box-id", sendDeviceId = false)
        var saved = false
        try {
            XtreamRepository.installAccountsForTest(listOf(account))
            XtreamRepository.persistWriteForTest = { _, _ -> }
            XtreamRepository.verifyForTest = { Result.success(Unit) }
            XtreamAddPage.openEdit(account.id)
            setContent {
                val state by XtreamRepository.uiState.collectAsState()
                NuvioTheme { LazyColumn { xtreamAddPlaylistContent(false, state, { saved = true }) } }
            }
            // UX146: a saved identity value opens Advanced by itself; collapsing hides, never clears.
            onNodeWithText("existing-box-id").performScrollTo().assertExists()
            onNodeWithText("Advanced").performScrollTo().performClick()
            onNodeWithText("existing-box-id").assertDoesNotExist()
            onNodeWithText("Save changes").performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) { saved }
            runOnIdle {
                assertEquals("existing-box-id", XtreamRepository.uiState.value.accounts.single().deviceId)
                assertFalse(XtreamRepository.uiState.value.accounts.single().sendDeviceId)
            }
        } finally {
            XtreamAddPage.openAdd()
            XtreamRepository.verifyForTest = null
            XtreamRepository.persistWriteForTest = null
            XtreamRepository.clearLocalState()
        }
    }
}
