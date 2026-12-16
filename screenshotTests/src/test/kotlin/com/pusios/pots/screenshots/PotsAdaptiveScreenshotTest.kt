@file:OptIn(ExperimentalResourceApi::class)

package com.pusios.pots.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
import com.pusios.pots.ui.DarkColorScheme
import com.pusios.pots.ui.Theme
import com.pusios.pots.ui.chat.ChatScreenContent
import com.pusios.pots.ui.chat.OnboardingPhase
import com.pusios.pots.ui.chat.OnboardingState
import com.pusios.pots.ui.potsik.PotsikStage
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.setResourceReaderAndroidContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/**
 * The adaptive matrix the 3.23.0 release is accepted on: the onboarding picker
 * at 320, 600 and 1200 dp with font scale 1.0 and 1.5. Each shot shows the
 * PlusVibeAPI card with its «Default» badge, the composer field and the
 * platform chips, so a wrapped badge or a character covering the composer is
 * visible in the picture itself.
 */
class PotsAdaptiveScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_9A.copy(softButtons = false),
        showSystemUi = true,
        maxPercentDifference = 0.1,
    )

    @Before
    fun setup() {
        setResourceReaderAndroidContext(paparazzi.context)
    }

    private fun onboardingState() = OnboardingState(phase = OnboardingPhase.Active, step = 1)

    private fun snapMatrix(widthDp: Int, fontScale: Float) {
        val base = DeviceConfig.PIXEL_9A
        val density = base.xdpi / 160f
        // Paparazzi normalises a PORTRAIT config so that width never exceeds
        // height: a 1200 dp wide window has to be rendered as landscape.
        val landscape = widthDp >= 900
        paparazzi.unsafeUpdateConfig(
            deviceConfig = base.copy(
                screenWidth = (widthDp * density).roundToInt(),
                screenHeight = (720 * density).roundToInt(),
                orientation = if (landscape) ScreenOrientation.LANDSCAPE else ScreenOrientation.PORTRAIT,
                softButtons = false,
                fontScale = fontScale,
            ),
            theme = "android:Theme.Material.NoActionBar",
        )
        paparazzi.snapshot {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                Theme(colorScheme = DarkColorScheme) {
                    ChatScreenContent(
                        uiState = ScreenshotTestData.chatOnboarding(onboardingState()),
                        potsikStage = PotsikStage(),
                    )
                }
            }
        }
    }

    @Test
    fun onboarding_320dp_font10() = snapMatrix(320, 1f)

    @Test
    fun onboarding_600dp_font10() = snapMatrix(600, 1f)

    @Test
    fun onboarding_1200dp_font10() = snapMatrix(1200, 1f)

    @Test
    fun onboarding_320dp_font15() = snapMatrix(320, 1.5f)

    @Test
    fun onboarding_600dp_font15() = snapMatrix(600, 1.5f)

    @Test
    fun onboarding_1200dp_font15() = snapMatrix(1200, 1.5f)
}
