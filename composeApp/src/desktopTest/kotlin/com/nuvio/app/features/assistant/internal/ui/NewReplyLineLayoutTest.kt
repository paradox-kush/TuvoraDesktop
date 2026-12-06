package com.nuvio.app.features.assistant.internal.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Live check 12-06b: the "New reply below" pill floated over the thread and covered the newest card's
 * Keep it / Delete buttons. PATTERN.md puts it on its own line above the composer, so the thread must end
 * where the line starts, never under it.
 */
@OptIn(ExperimentalTestApi::class)
class NewReplyLineLayoutTest {

    @Test
    fun `the new reply line never covers the thread`() = runComposeUiTest {
        setContent {
            Box(Modifier.size(width = 384.dp, height = 600.dp)) {
                ThreadWithNewReplyLine(
                    showLine = true,
                    thread = { Box(Modifier.fillMaxSize().testTag("thread")) },
                    line = { Box(Modifier.width(160.dp).height(36.dp).testTag("line")) },
                )
            }
        }
        val thread = onNodeWithTag("thread").getBoundsInRoot()
        val line = onNodeWithTag("line").getBoundsInRoot()
        assertTrue(line.top >= thread.bottom, "line top ${line.top} must be at or below thread bottom ${thread.bottom}")
    }

    @Test
    fun `without the line the thread takes the whole height`() = runComposeUiTest {
        setContent {
            Box(Modifier.size(width = 384.dp, height = 600.dp)) {
                ThreadWithNewReplyLine(
                    showLine = false,
                    thread = { Box(Modifier.fillMaxSize().testTag("thread")) },
                    line = { Box(Modifier.width(160.dp).height(36.dp).testTag("line")) },
                )
            }
        }
        val thread = onNodeWithTag("thread").getBoundsInRoot()
        assertTrue(thread.bottom == 600.dp, "thread bottom ${thread.bottom} should be 600.dp")
        onNodeWithTag("line").assertDoesNotExist()
    }
}
