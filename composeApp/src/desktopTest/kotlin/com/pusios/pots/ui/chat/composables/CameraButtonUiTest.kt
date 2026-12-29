// The Hands-Free camera button without a device: the lens menu behind a long press and the
// frame indicator dot. Pixels are the goldens' job; this checks what the owner sees and what
// the callbacks receive.

package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import pots.composeapp.generated.resources.hands_free_camera_viewfinder_content_description
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    /**
     * The viewfinder is a floating mini-frame under the camera button: the button's own width
     * (48 dp) and a 3:4 portrait height (64 dp). It exists only while the camera is on, it sits
     * on its own top layer (Popup) so the bar and the button keep their exact bounds, and it is
     * a passive picture — no click action, the tap still reaches the button.
     */
    @Test
    fun `viewfinder hangs under the button only while the camera is on and never shifts the layout`() = runComposeUiTest {
        val cameraLabel = text(Res.string.hands_free_camera_content_description)
        val viewfinderLabel = text(Res.string.hands_free_camera_viewfinder_content_description)
        val state = mutableStateOf(
            HandsFreeCameraState(supported = true, enabled = false, availableLenses = listOf(CameraLens.Back)),
        )
        var toggles = 0
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(360.dp, 56.dp).testTag("bar")) {
                        CameraButton(
                            state = state.value,
                            onToggle = { toggles++ },
                            onSelectLens = {},
                            cameraPreview = { modifier -> Box(modifier.testTag("fake-camera-preview")) },
                        )
                    }
                }
            }
        }

        // Camera off: no viewfinder, the preview slot is never composed.
        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("fake-camera-preview", useUnmergedTree = true).assertDoesNotExist()
        val barOff = onNodeWithTag("bar").fetchSemanticsNode().boundsInRoot
        val buttonOff = onNodeWithContentDescription(cameraLabel).fetchSemanticsNode().boundsInRoot

        runOnIdle { state.value = state.value.copy(enabled = true) }
        waitForIdle()

        // Camera on: the live preview is rendered inside the viewfinder frame.
        onNodeWithTag("fake-camera-preview", useUnmergedTree = true).assertExists()
        val viewfinder = onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(48f, viewfinder.size.width.toFloat(), 1f, "viewfinder is exactly as wide as the camera button")
        assertEquals(64f, viewfinder.size.height.toFloat(), 1f, "viewfinder keeps the 3:4 portrait frame")

        // The bar and the button keep their exact bounds: the viewfinder lives on a Popup layer.
        assertEquals(barOff, onNodeWithTag("bar").fetchSemanticsNode().boundsInRoot, "the bar must not change size")
        val buttonOn = onNodeWithContentDescription(cameraLabel).fetchSemanticsNode().boundsInRoot
        assertEquals(buttonOff, buttonOn, "the button must not move or resize")

        // It hangs right under the button, sharing its left edge (same width = centered).
        val buttonInWindow = onNodeWithContentDescription(cameraLabel).fetchSemanticsNode().boundsInWindow
        val viewfinderInWindow = viewfinder.boundsInWindow
        assertEquals(buttonInWindow.left, viewfinderInWindow.left, 0.5f, "viewfinder shares the button's left edge")
        assertEquals(buttonInWindow.bottom + 4f, viewfinderInWindow.top, 0.5f, "viewfinder sits 4 dp under the button")

        // A passive picture: no click action of its own, the tap still toggles the camera.
        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        onNodeWithContentDescription(cameraLabel).performClick()
        assertEquals(1, toggles, "the viewfinder must not swallow the button's tap")

        // Switching the camera off removes the viewfinder at once.
        runOnIdle { state.value = state.value.copy(enabled = false) }
        waitForIdle()
        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("fake-camera-preview", useUnmergedTree = true).assertDoesNotExist()
    }

    /** The RU/EN description is the only label the viewfinder carries; the button keeps its own. */
    @Test
    fun `viewfinder carries its own description and no second clickable node appears`() = runComposeUiTest {
        val cameraLabel = text(Res.string.hands_free_camera_content_description)
        val viewfinderLabel = text(Res.string.hands_free_camera_viewfinder_content_description)

        setContent {
            MaterialTheme {
                CameraButton(
                    state = cameraOn(),
                    onToggle = {},
                    onSelectLens = {},
                    cameraPreview = {},
                )
            }
        }

        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertExists()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().let { clickable ->
            assertEquals(1, clickable.size, "only the camera button is clickable")
        }
        onNodeWithContentDescription(cameraLabel).assertExists()
    }
}
