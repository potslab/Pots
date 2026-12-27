package com.pusios.pots.tools

import com.pusios.pots.network.tools.ToolInfo
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_file_reputation_description
import pots.composeapp.generated.resources.tool_file_reputation_name
import pots.composeapp.generated.resources.tool_network_probe_description
import pots.composeapp.generated.resources.tool_network_probe_name
import pots.composeapp.generated.resources.tool_network_scan_description
import pots.composeapp.generated.resources.tool_network_scan_name

/**
 * Display metadata for the three network/security tools (`network_scan`, `network_probe`,
 * `file_reputation`). They live in commonMain so every platform's `getPlatformToolDefinitions()`
 * resolves their names and offers the per-tool switch in Settings → Tools; all three ship
 * enabled and are read-only (uploads require explicit two-step consent).
 */
object SecurityTools {

    val toolInfos: List<ToolInfo> = listOf(
        ToolInfo(
            id = NetworkScanTool.ID,
            name = "Network scan",
            description = "Find live hosts and open TCP ports on the local network (private ranges only)",
            nameRes = Res.string.tool_network_scan_name,
            descriptionRes = Res.string.tool_network_scan_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = NetworkProbeTool.ID,
            name = "Network probe",
            description = "Check DNS, TCP ports, TLS certificate, HTTP status, redirects and security headers",
            nameRes = Res.string.tool_network_probe_name,
            descriptionRes = Res.string.tool_network_probe_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = FileReputationTool.ID,
            name = "File reputation",
            description = "Look up file hash, URL, domain or IP reputation via VirusTotal (hash first, upload only on consent)",
            nameRes = Res.string.tool_file_reputation_name,
            descriptionRes = Res.string.tool_file_reputation_description,
            isEnabled = true,
            userToggleable = true,
        ),
    )
}
