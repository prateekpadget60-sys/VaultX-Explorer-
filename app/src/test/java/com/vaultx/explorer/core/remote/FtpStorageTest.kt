package com.vaultx.explorer.core.remote

import java.io.File
import java.util.concurrent.TimeUnit
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.ssl.SslConfigurationFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A real FTP server that keeps its files in [home]. The user is "me", the password "secret". */
fun ftpServer(home: File, keys: File? = null): Pair<FtpServer, Int> {
    val listener = ListenerFactory().apply {
        port = 0
        serverAddress = "127.0.0.1"
        if (keys != null) sslConfiguration = SslConfigurationFactory().apply {
            keystoreFile = keys
            keystorePassword = "changeit"
        }.createSslConfiguration()
    }.createListener()
    val factory = FtpServerFactory()
    factory.addListener("default", listener)
    factory.userManager.save(BaseUser().apply {
        name = "me"
        password = "secret"
        homeDirectory = home.path
        authorities = listOf(WritePermission())
    })
    return factory.createServer().also { it.start() } to listener.port
}

class FtpStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private var server: FtpServer? = null

    @After fun tearDown() { server?.stop() }

    private fun start(keys: File? = null): Connection {
        val (started, port) = ftpServer(tmp.newFolder("home"), keys)
        server = started
        return Connection("1", RemoteKind.FTP, "Test", "127.0.0.1", port, "me", "secret", encrypted = keys != null)
    }

    private fun keys(): File {
        val file = File(tmp.root, "keys.jks")
        val tool = File(System.getProperty("java.home"), "bin/keytool").path
        val run = ProcessBuilder(
            tool, "-genkeypair", "-keystore", file.path, "-storepass", "changeit", "-keyalg", "RSA", "-dname", "CN=home", "-alias", "a",
        ).redirectErrorStream(true).start()
        assertTrue(run.waitFor(30, TimeUnit.SECONDS) && file.exists())
        return file
    }

    @Test fun `does everything over plain FTP`() {
        val c = start()
        exercise("/", tmp.newFolder("phone")) { FtpStorage(c) }
    }

    @Test fun `asks about an unknown certificate, then works with it and refuses another`() {
        val c = start(keys())
        val e = problemOf { FtpStorage(c) }
        assertEquals(RemoteProblem.CERTIFICATE, e.problem)
        exercise("/", tmp.newFolder("phone")) { FtpStorage(c.copy(certificate = e.certificate)) }
        assertEquals(RemoteProblem.CERTIFICATE, problemOf { FtpStorage(c.copy(certificate = "00:11")) }.problem)
    }

    @Test fun `never falls back to an open connection by itself`() {
        assertEquals(RemoteProblem.NO_ENCRYPTION, problemOf { FtpStorage(start().copy(encrypted = true)) }.problem)
    }

    @Test fun `says what went wrong`() {
        val c = start()
        assertEquals(RemoteProblem.BAD_LOGIN, problemOf { FtpStorage(c.copy(password = "no")) }.problem)
        assertEquals(RemoteProblem.UNREACHABLE, problemOf { FtpStorage(c.copy(port = 1)) }.problem)
        assertEquals(RemoteProblem.MISSING, problemOf { FtpStorage(c.copy(folder = "nowhere")) }.problem)
    }

    @Test fun `starts in the chosen folder`() {
        val c = start()
        FtpStorage(c).use { it.createFolder(it.createFolder("/", "a b").ref, "c") }
        FtpStorage(c.copy(folder = "a b")).use { s -> assertEquals(listOf("/a b/c"), s.list(s.root).map { it.ref }) }
    }
}
