package com.pusios.pots.data

import com.pusios.pots.camera.CameraLens
import com.pusios.pots.skills.BuiltInSkills
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Live-camera prompt block and settings: the compact rules appear only while the camera is
 * on and the model can call `camera_capture`; the lens and the local-analysis switch
 * persist between launches.
 */
class LiveCameraPromptTest {

    private val runtime = ChatPromptRuntimeContext(
        nowLocalIsoWithOffset = "2026-12-27T12:00:00+03:00",
        timeZoneId = "Europe/Moscow",
        nowUtcIsoString = "2026-12-27T09:00:00Z",
        platform = "Test",
        modelId = "test-model",
        providerName = "Test Provider",
    )

    private fun prompt(
        toolNames: Set<String> = setOf("get_local_time", "camera_capture"),
        cameraActive: Boolean = false,
    ): String = buildChatSystemPrompt(
        variant = SystemPromptVariant.CHAT_REMOTE,
        soul = "You are Pots.",
        hasTools = true,
        toolNames = toolNames,
        memoryEnabled = false,
        schedulingEnabled = false,
        memoryInstructions = null,
        generalMemories = emptyList(),
        preferenceMemories = emptyList(),
        learningMemories = emptyList(),
        errorMemories = emptyList(),
        pendingTasks = emptyList(),
        heartbeatAdditions = emptyList(),
        emailAccounts = emptyList(),
        runtime = runtime,
        uiMode = ChatPromptUiMode.NONE,
        cameraActive = cameraActive,
    )

    @Test
    fun `live camera section renders only when camera is on and the tool is present`() {
        val on = prompt(cameraActive = true)
        assertTrue("## Live camera" in on)
        assertTrue("camera_capture" in on)
        assertTrue("camera_limit_reached" in on)

        val off = prompt(cameraActive = false)
        assertFalse("## Live camera" in off)
        assertFalse("camera_limit_reached" in off)

        val withoutTool = prompt(toolNames = setOf("get_local_time"), cameraActive = true)
        assertFalse("## Live camera" in withoutTool)
    }

    @Test
    fun `lens choice defaults to back and persists`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        assertEquals(CameraLens.Back, settings.getHandsFreeCameraLens())

        settings.setHandsFreeCameraLens(CameraLens.Front)
        assertEquals(CameraLens.Front, AppSettings(raw).getHandsFreeCameraLens())
        assertEquals(CameraLens.Front, settings.getHandsFreeCameraLens())
    }

    @Test
    fun `local camera analysis is on by default and can be switched off`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        assertTrue(settings.isCameraLocalAnalysisEnabled())

        settings.setCameraLocalAnalysisEnabled(false)
        assertFalse(AppSettings(raw).isCameraLocalAnalysisEnabled())
    }

    @Test
    fun `live-camera skill is built-in and available out of the box`() {
        assertTrue(BuiltInSkills.LIVE_CAMERA in BuiltInSkills.SYSADMIN_SKILL_IDS)
        val settings = AppSettings(MapSettings())
        settings.setActiveProfileSkillIds(emptySet())
        assertTrue(settings.isActiveProfileSkillEnabled(BuiltInSkills.LIVE_CAMERA))
    }
}
