package dev.pidesk.app.data

import dev.pidesk.app.model.HostProfile
import java.io.File

object FfiSessionFactory {
    suspend fun connectSsh(
        profile: HostProfile,
        secret: String?,
        privateKeyPem: String?,
        expectedFingerprint: String?,
        cacheDir: File
    ): SshConnectResult = SshConnectResult.NativeLibsMissing
}
