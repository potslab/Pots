package com.pusios.pots.ui.chat

import com.pusios.pots.camera.CameraFramePolicy
import com.pusios.pots.camera.CameraLens
import com.pusios.pots.camera.FakeCameraGateway
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.camera.sharpImage
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.testutil.FakeDataRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelCameraTest {

    private val testDispatcher = StandardTestDispatcher()
    private val unconfinedDispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeRepository: FakeDataRepository

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeDataRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun controller(
        gateway: FakeCameraGateway,
        enabled: Boolean = true,
        chatActive: Boolean = true,
    ): HandsFreeCameraController {
        val controller = HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + unconfinedDispatcher),
            nowMs = { 0L },
        )
        controller.bindGateway(gateway)
        controller.setChatActive(chatActive)
        if (enabled) controller.toggle()
        return controller
    }

    private fun viewModel(cameraController: HandsFreeCameraController?): ChatViewModel {
        val noOpScheduler = TaskScheduler(fakeRepository, enabled = false)
        return ChatViewModel(
            fakeRepository,
            noOpScheduler,
            unconfinedDispatcher,
            cameraController = cameraController,
        )
    }

    /**
     * `state` is a `stateIn(WhileSubscribed)` flow, so reading `.value` without a collector
     * returns the initial snapshot. Tests that assert on emitted state keep it subscribed.
     */
    private fun TestScope.observe(vm: ChatViewModel) {
        backgroundScope.launch(unconfinedDispatcher) { vm.state.collect {} }
    }

    @Test
    fun `camera off keeps the old send path with no attachments`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway()
        val controller = controller(gateway, enabled = false)
        val vm = viewModel(controller)

        vm.state.value.actions.ask("что на фото?")
        advanceUntilIdle()

        assertEquals(1, fakeRepository.askCalls.size)
        assertTrue(fakeRepository.lastAskCameraFrames.isEmpty())
        assertNull(fakeRepository.lastAskCameraDeadline, "no frame, no camera budget to spend")
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `camera on attaches a fresh frame to the sent request`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway()
        val controller = controller(gateway)
        gateway.queued += sharpImage(tag = 9)
        val vm = viewModel(controller)
        observe(vm)

        vm.state.value.actions.ask("что это?")
        advanceUntilIdle()

        val frame = fakeRepository.lastAskCameraFrames.single()
        assertEquals("image/jpeg", frame.mimeType)
        assertEquals(9.toByte(), frame.jpegBytes.first())
        assertEquals(1, gateway.captures)
        // The same frame is attached to the stored user message so later turns can see it.
        val userMessage = fakeRepository.chatHistory.value.last { it.role == History.Role.USER }
        val attachment = userMessage.attachments.single()
        assertEquals("image/jpeg", attachment.mimeType)
        assertEquals(Base64.encode(frame.jpegBytes), attachment.data)
        assertTrue(attachment.fileName?.startsWith("camera-frame-") == true)
        assertNull(vm.state.value.snackbarMessage)
        // The send carries one shared deadline for the shutter + description, started before
        // the shutter (the repository spends only what the capture left).
        val deadline = fakeRepository.lastAskCameraDeadline
        assertNotNull(deadline)
        assertEquals(CameraFramePolicy.SEND_BUDGET_MS, deadline.budgetMs)
    }

    @Test
    fun `shutter failure still sends the text and shows a soft notice`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway().apply { captureFails = true }
        val controller = controller(gateway)
        val vm = viewModel(controller)
        observe(vm)

        vm.state.value.actions.ask("что это?")
        advanceUntilIdle()

        assertEquals(1, fakeRepository.askCalls.size)
        assertTrue(fakeRepository.lastAskCameraFrames.isEmpty())
        assertNotNull(vm.state.value.snackbarMessage)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `camera from the front lens is attached with the same flow`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway()
        val controller = controller(gateway)
        controller.switchLens()
        assertEquals(CameraLens.Front, controller.state.value.lens)
        val vm = viewModel(controller)

        vm.state.value.actions.ask("посмотри на меня")
        advanceUntilIdle()

        assertEquals(1, fakeRepository.lastAskCameraFrames.size)
    }

    @Test
    fun `leaving the chat screen releases the camera so the next send carries no frame`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway()
        val controller = controller(gateway)
        controller.setChatActive(false)
        val vm = viewModel(controller)
        observe(vm)

        vm.state.value.actions.ask("что на фото?")
        advanceUntilIdle()

        assertEquals(1, fakeRepository.askCalls.size)
        assertTrue(fakeRepository.lastAskCameraFrames.isEmpty())
        assertNull(fakeRepository.lastAskCameraDeadline)
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `regenerate without a new question does not take a frame`() = runTest(testDispatcher) {
        val gateway = FakeCameraGateway()
        val controller = controller(gateway)
        val vm = viewModel(controller)

        vm.state.value.actions.ask(" ")
        advanceUntilIdle()

        assertEquals(0, gateway.captures)
        assertTrue(fakeRepository.lastAskCameraFrames.isEmpty())
    }
}
