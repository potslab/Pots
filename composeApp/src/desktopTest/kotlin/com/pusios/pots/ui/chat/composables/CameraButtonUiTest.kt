// The Hands-Free camera button without a device: the lens menu behind a long press and the
// frame indicator dot. Pixels are the goldens' job; this checks what the owner sees and what
// the callbacks receive.

package com.pusios.pots.ui.chat.composables

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.camera.CAMERA_FRAME_AFTERGLOW_MS
import com.pusios.pots.camera.CameraLens
import com.pusios.pots.camera.HandsFreeCameraState
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.hands_free_camera_content_description
import pots.composeapp.generated.resources.hands_free_camera_frame_capturing
import pots.composeapp.generated.resources.hands_free_camera_frame_delivered
import pots.composeapp.generated.resources.hands_free_camera_lens_back
import pots.composeapp.generated.resources.hands_free_camera_lens_front
import pots.composeapp.generated.resources.hands_free_camera_lens_requires_camera
import pots.composeapp.generated.resources.hands_free_camera_state_off
import pots.composeapp.generated.resources.hands_free_camera_state_ready
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CameraButtonUiTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun cameraOn(lens: CameraLens = CameraLens.Back, lenses: List<CameraLens> = listOf(CameraLens.Back, CameraLens.Front)) = HandsFreeCameraState(
        supported = true,
        enabled = true,
        lens = lens,
        availableLenses = lenses,
    )

    @Test
    fun `long press opens the lens menu with both cameras and the current one marked`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                CameraButton(state = cameraOn(), onToggle = {}, onSelectLens = {})
            }
        }

        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).performTouchInput { longClick() }

        onNodeWithText(text(Res.string.hands_free_camera_lens_back)).assertIsSelected()
        onNodeWithText(text(Res.string.hands_free_camera_lens_front)).assertIsNotSelected()
    }

    @Test
    fun `a single camera still shows one honest menu item`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                CameraButton(
                    state = cameraOn(lens = CameraLens.Back, lenses = listOf(CameraLens.Back)),
                    onToggle = {},
                    onSelectLens = {},
                )
            }
        }

        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).performTouchInput { longClick() }

        onNodeWithText(text(Res.string.hands_free_camera_lens_back)).assertIsSelected()
        onAllNodesWithText(text(Res.string.hands_free_camera_lens_front)).assertCountEquals(0)
    }

    @Test
    fun `choosing the front camera from the menu calls back with that lens`() = runComposeUiTest {
        val selected = mutableListOf<CameraLens>()
        setContent {
            MaterialTheme {
                CameraButton(state = cameraOn(), onToggle = {}, onSelectLens = { selected += it })
            }
        }

        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).performTouchInput { longClick() }
        onNodeWithText(text(Res.string.hands_free_camera_lens_front)).performClick()

        assertEquals(listOf(CameraLens.Front), selected)
        onAllNodesWithText(text(Res.string.hands_free_camera_lens_front)).assertCountEquals(0)
    }

    @Test
    fun `a tap toggles the camera and never opens the menu`() = runComposeUiTest {
        var toggles = 0
        setContent {
            MaterialTheme {
                CameraButton(state = cameraOn(), onToggle = { toggles++ }, onSelectLens = {})
            }
        }

        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).performClick()

        assertEquals(1, toggles)
        onAllNodesWithText(text(Res.string.hands_free_camera_lens_back)).assertCountEquals(0)
    }

    @Test
    fun `long press with the camera off explains that the camera must be on`() = runComposeUiTest {
        val selected = mutableListOf<CameraLens>()
        setContent {
            MaterialTheme {
                CameraButton(
                    state = HandsFreeCameraState(supported = true, enabled = false),
                    onToggle = {},
                    onSelectLens = { selected += it },
                )
            }
        }

        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).performTouchInput { longClick() }

        onNodeWithText(text(Res.string.hands_free_camera_lens_requires_camera)).assertExists()
        onAllNodesWithText(text(Res.string.hands_free_camera_lens_back)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.hands_free_camera_lens_front)).assertCountEquals(0)
        assertTrue(selected.isEmpty())
    }

    /** The dot's state is announced on the button itself as its stateDescription. */
    private fun ComposeUiTest.assertDotState(resource: StringResource) {
        onNodeWithContentDescription(text(Res.string.hands_free_camera_content_description)).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(resource)),
        )
    }

    @Test
    fun `dot is ready at rest, capturing during a shutter and delivered after a frame`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var now = 10_000L
        val state = mutableStateOf(cameraOn())
        setContent {
            MaterialTheme {
                CameraButton(state = state.value, onToggle = {}, onSelectLens = {}, nowMs = { now })
            }
        }
        mainClock.advanceTimeByFrame()

        // At rest the dot is the dim badge and the button says the camera is ready.
        assertDotState(Res.string.hands_free_camera_state_ready)

        // An open shutter lights and pulses the dot.
        state.value = state.value.copy(capturing = true)
        mainClock.advanceTimeByFrame()
        assertDotState(Res.string.hands_free_camera_frame_capturing)

        // A delivered frame keeps the dot lit for the afterglow, even with capturing already off.
        state.value = state.value.copy(capturing = false, framesCaptured = 1, lastFrameDeliveredAtMs = now)
        mainClock.advanceTimeByFrame()
        assertDotState(Res.string.hands_free_camera_frame_delivered)

        // After the window the dot falls back to the idle badge.
        now += CAMERA_FRAME_AFTERGLOW_MS + 1
        mainClock.advanceTimeBy(CAMERA_FRAME_AFTERGLOW_MS + 1)
        assertDotState(Res.string.hands_free_camera_state_ready)
    }

    @Test
    fun `dot reports a camera that is off`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                CameraButton(
                    state = HandsFreeCameraState(supported = true, enabled = false),
                    onToggle = {},
                    onSelectLens = {},
                    nowMs = { 0L },
                )
            }
        }

        assertDotState(Res.string.hands_free_camera_state_off)
    }
}
