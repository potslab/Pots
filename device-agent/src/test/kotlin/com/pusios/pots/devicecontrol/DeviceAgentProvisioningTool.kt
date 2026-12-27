package com.pusios.pots.devicecontrol

import java.io.File

/**
 * Developer helper, test classpath only: writes a fresh signed provisioning block so a packaged
 * distribution can be smoke-tested by hand (`./gradlew :device-agent:writeTestProvisioning`).
 * Never shipped in the agent distribution (it holds a throwaway controller private key).
 */
object DeviceAgentProvisioningTool {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) error("usage: DeviceAgentProvisioningTool <output provisioning.json>")
        val controller = ControllerIdentity.create()
        val now = System.currentTimeMillis() / 1000
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 30 * 60L)
        val out = File(args[0])
        out.parentFile?.mkdirs()
        out.writeText(DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning))
        println("wrote ${out.absolutePath}")
        println("controller_id=${controller.controllerId} expires_at=${provisioning.expiresAt}")
    }
}
