package dev.pidesk.app.data

import dev.pidesk.app.model.HostProfile

object FfiSessionFactory {
    fun connectSsh(
        profile: HostProfile,
        secret: String?,
        expectedFingerprint: String?
    ): SshConnectResult = SshConnectResult.NativeLibsMissing
}
