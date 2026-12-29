package dev.pidesk.app.data

import dev.pidesk.app.model.HostProfile

object FfiSessionFactory {
    suspend fun connectSsh(
        profile: HostProfile,
        secret: String?,
        privateKeyPem: String?,
        expectedFingerprint: String?,
        resolvedHostnameOverride: String? = null
    ): SshConnectResult = SshConnectResult.NativeLibsMissing
}
