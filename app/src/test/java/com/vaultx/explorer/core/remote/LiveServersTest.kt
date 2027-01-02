package com.vaultx.explorer.core.remote

import java.security.Security
import javax.net.ssl.SSLContext
import org.conscrypt.Conscrypt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Against real servers. Skipped unless these are set, each as "host:port user password": VAULTX_TEST_SMB, with a share
 * "Photos" open to guests and "Docs" for the user, and VAULTX_TEST_FTPS, with a certificate of its own.
 */
class LiveServersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun server(variable: String, kind: RemoteKind): Connection {
        val text = System.getenv(variable)
        assumeTrue("$variable is not set", text != null)
        val (address, user, password) = text!!.split(' ', limit = 3)
        val (host, port) = address.split(':')
        return Connection("live", kind, "Live", host, port.toInt(), user, password)
    }

    @Test fun `shared folder`() {
        val c = server("VAULTX_TEST_SMB", RemoteKind.SMB)
        SmbStorage(c).use { assertEquals(setOf("Docs", "Photos"), it.list(it.root).map { s -> s.name }.toSet()) }
        SmbStorage(c).use { it.createFolder("Docs", "exercise") }
        exercise("Docs/exercise", tmp.root) { SmbStorage(c) }
        SmbStorage(c.copy(folder = "Docs")).use { s -> s.delete(s.list(s.root).single { it.name == "exercise" }) }
    }

    @Test fun `shared folder as a guest, and with a wrong password`() {
        val c = server("VAULTX_TEST_SMB", RemoteKind.SMB)
        SmbStorage(c.copy(user = "", password = "")).use { s ->
            assertEquals(2, s.list("").size)
            s.list("Photos")
            assertEquals(RemoteProblem.NO_PERMISSION, problemOf { s.list("Docs") }.problem)
            assertEquals(RemoteProblem.MISSING, problemOf { s.list("Nowhere") }.problem)
        }
        assertEquals(RemoteProblem.BAD_LOGIN, problemOf { SmbStorage(c.copy(password = "wrong")) }.problem)
        assertEquals(RemoteProblem.UNREACHABLE, problemOf { SmbStorage(c.copy(port = 1)) }.problem)
    }

    @Test fun `encrypted FTP server that wants the data connection to continue the session`() = strictServer()

    @Test fun `the same with the TLS library of Android`() {
        val android = Conscrypt.newProvider()
        // Robolectric leaves one of the same name behind in this process, and then a second is not accepted.
        val before = Security.getProvider(android.name)
        Security.removeProvider(android.name)
        Security.insertProviderAt(android, 1)
        try {
            assertEquals(android, SSLContext.getInstance("TLS").provider)
            strictServer()
        } finally {
            Security.removeProvider(android.name)
            if (before != null) Security.addProvider(before)
        }
    }

    private fun strictServer() {
        val c = server("VAULTX_TEST_FTPS", RemoteKind.FTP)
        val untrusted = problemOf { FtpStorage(c) }
        assertEquals(RemoteProblem.CERTIFICATE, untrusted.problem)
        assertNotNull(untrusted.certificate)
        val trusted = c.copy(certificate = untrusted.certificate)
        val folder = FtpStorage(trusted).use { s ->
            s.list(s.root).filter { it.name == "exercise" }.forEach(s::delete)
            s.createFolder(s.root, "exercise").ref
        }
        exercise(folder, tmp.root) { FtpStorage(trusted) }
        assertEquals(RemoteProblem.BAD_LOGIN, problemOf { FtpStorage(trusted.copy(password = "wrong")) }.problem)
    }
}
