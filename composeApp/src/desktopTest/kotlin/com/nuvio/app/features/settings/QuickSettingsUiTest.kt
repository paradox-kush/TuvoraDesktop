package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.mdblist.MdbListSettings
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class QuickSettingsUiTest {
    @Test fun configuredDisabledRatingsExplainHowToEnableThem() = runComposeUiTest {
        setContent { NuvioTheme { LazyColumn {
            mdbListSettingsContent(false, MdbListSettings(apiKey = "synthetic-test-key"))
        } } }
        onNodeWithText("Ratings are off. Turn on Enable MDBList Ratings to show them.").assertExists()
    }
}
