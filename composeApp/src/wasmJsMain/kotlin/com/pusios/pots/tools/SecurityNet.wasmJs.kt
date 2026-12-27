package com.pusios.pots.tools

private object WasmNetworkProbe : NetworkProbe {
    override suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe = TcpProbe(open = false, error = "unsupported_platform")

    override suspend fun dns(host: String): DnsLookup = DnsLookup(error = "unsupported_platform")

    override suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate = TlsCertificate(error = "unsupported_platform")
}

actual fun createNetworkProbe(): NetworkProbe = WasmNetworkProbe

actual fun localFilePathSize(path: String): Long? = null

actual fun readLocalFilePath(path: String, maxBytes: Long): ByteArray? = null
