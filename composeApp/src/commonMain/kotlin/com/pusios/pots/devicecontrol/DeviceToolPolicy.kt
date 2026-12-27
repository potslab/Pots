package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpToolDefinition

/**
 * When the controller must ask the owner before calling a remote device tool.
 *
 * Annotations come from the device agent, which is a trusted server only after the pinned mTLS
 * handshake — but a missing annotation is never treated as "safe": tools without explicit
 * `readOnlyHint = true` (and every tool marked `destructiveHint = true`) need a confirmation.
 */
object DeviceToolPolicy {
    fun requiresConfirmation(tool: McpToolDefinition): Boolean {
        val annotations = tool.annotations ?: return true
        return annotations.readOnlyHint != true || annotations.destructiveHint == true
    }
}
