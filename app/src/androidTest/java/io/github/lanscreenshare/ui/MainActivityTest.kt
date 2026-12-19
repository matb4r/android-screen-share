package io.github.lanscreenshare.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsIdleWithOptionalPairingOff() {
        compose.onNodeWithText("Idle").assertExists()
        compose.onNodeWithText("Start").assertIsEnabled()
        val pairing = compose.onNodeWithText("Require pairing code")
        pairing.assertIsOff().performClick().assertIsOn()
    }
}
