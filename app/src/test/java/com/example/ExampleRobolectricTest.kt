package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.audio.LocalWakeWordDetector
import com.example.commands.AndroidCommandExecutor
import com.example.commands.DeviceCommand
import com.example.data.local.BixbyLanguage
import com.example.ui.screens.AssistantScreen
import com.example.ui.theme.BixbyTheme
import com.example.ui.viewmodel.AssistantOrbPhase
import com.example.ui.viewmodel.BixbyUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name is BIXBY`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("BIXBY", appName)
    }

    @Test
    fun `wake word detects Hey Bixby in English and Hindi and extracts trailing command`() {
        val plainWake = LocalWakeWordDetector.extractWakeCommand("Hey Bixby")
        assertNotNull(plainWake)
        assertNull(plainWake?.trailingCommand)

        val inlineCommand = LocalWakeWordDetector.extractWakeCommand("Hey Bixby open YouTube")
        assertNotNull(inlineCommand)
        assertEquals("open youtube", inlineCommand?.trailingCommand)

        val hindiWake = LocalWakeWordDetector.extractWakeCommand("हे बिक्सबी समय बताओ")
        assertNotNull(hindiWake)
        assertEquals("समय बताओ", hindiWake?.trailingCommand)

        val unrelated = LocalWakeWordDetector.extractWakeCommand("What is the weather in Tokyo")
        assertNull(unrelated)
    }

    @Test
    fun `command matcher flags sensitive actions and executes time query`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = AndroidCommandExecutor(context)

        val youtubeCmd = executor.tryMatchDirectCommand("open youtube", BixbyLanguage.ENGLISH)
        assertTrue(youtubeCmd is DeviceCommand.OpenApp)
        assertFalse(youtubeCmd!!.requiresConfirmation)

        val whatsappCmd = executor.tryMatchDirectCommand("open whatsapp", BixbyLanguage.ENGLISH)
        assertTrue(whatsappCmd is DeviceCommand.OpenApp)
        assertTrue(whatsappCmd!!.requiresConfirmation)

        val settingsCmd = executor.tryMatchDirectCommand("open settings", BixbyLanguage.ENGLISH)
        assertTrue(settingsCmd is DeviceCommand.OpenSettings)
        assertTrue(settingsCmd!!.requiresConfirmation)

        val timeCmd = executor.tryMatchDirectCommand("what time is it", BixbyLanguage.ENGLISH)
        assertEquals(DeviceCommand.TellTimeAndDate, timeCmd)

        val timeResult = executor.execute(DeviceCommand.TellTimeAndDate, BixbyLanguage.ENGLISH)
        assertTrue(timeResult.success)
        assertTrue(timeResult.spokenMessage.contains("It's "))
    }

    @Test
    fun `assistant screen renders BIXBY orb, status pill, and controls`() {
        composeRule.setContent {
            BixbyTheme {
                AssistantScreen(
                    uiState = BixbyUiState(
                        orbPhase = AssistantOrbPhase.WAKE_STANDBY,
                        hasMicPermission = true
                    ),
                    messages = emptyList(),
                    onOrbOrMicClick = {},
                    onInterruptClick = {},
                    onToggleLiveMode = {},
                    onToggleLanguage = {},
                    onSubmitText = {},
                    onConfirmPending = {},
                    onCancelPending = {},
                    onDismissError = {},
                    onRequestMicPermission = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("BIXBY").assertIsDisplayed()
        composeRule.onNodeWithTag("bixby_orb_button").assertIsDisplayed()
        composeRule.onNodeWithTag("bixby_waveform").assertIsDisplayed()
        composeRule.onNodeWithTag("wake_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("orb_phase_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("primary_mic_button").assertIsDisplayed()
    }

    @Test
    fun `model store accurately reports missing custom openWakeWord models`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inventory = com.example.audio.WakeWordModelStore.inspectInventory(context)
        assertFalse(inventory.isComplete)
        assertFalse(inventory.hasHeyBixbyModel)
    }
}
