package dev.androidpoet.kmpcli

import platform.posix.close
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    // Short on purpose: a socket's path may only be 103 bytes long.
    private val home = "/tmp/kmpcli-wire-${Random.nextInt().toUInt()}".also(::makeDirs)

    @Test
    fun test_connectTo_listeningSocket_carriesLinesBothWays() {
        val listener = listenAt("$home/s")
        val client = connectTo("$home/s")!!
        val server = acceptOn(listener)!!

        writeLine(client, "héllo")
        writeLine(client, "again")
        val received = LineReader(server).receive()
        writeLine(server, "back")
        val answered = LineReader(client).receive()

        assertEquals(listOf("héllo", "again"), received)
        assertEquals(listOf("back"), answered)
        listOf(client, server, listener).forEach { close(it) }
    }

    @Test
    fun test_connectTo_nobodyListening_returnsNull() {
        assertNull(connectTo("$home/none"))
    }

    @Test
    fun test_connectTo_pathLongerThanASocketAddress_stillConnectsAndStaysInTheDirectory() {
        val deep = "$home/" + "d".repeat(120)
        makeDirs(deep)
        val before = currentDir()
        val listener = listenAt("$deep/s")
        val client = connectTo("$deep/s")!!
        val server = acceptOn(listener)!!

        writeLine(client, "far")

        assertEquals(listOf("far"), LineReader(server).receive())
        assertEquals(before, currentDir())
        listOf(client, server, listener).forEach { close(it) }
    }

    @Test
    fun test_connectTo_longPathWhoseDirectoryIsMissing_returnsNull() {
        assertNull(connectTo("$home/" + "m".repeat(120) + "/s"))
    }

    @Test
    fun test_listenAt_anySocket_isClosedToOtherUsers() {
        val listener = listenAt("$home/s")

        val mode = runCommand("stat", "-f", "%Sp", "$home/s").output.trim()

        assertEquals("srwx------", mode)
        close(listener)
    }

    @Test
    fun test_receive_otherSideClosed_returnsNull() {
        val listener = listenAt("$home/s")
        val client = connectTo("$home/s")!!
        val server = acceptOn(listener)!!

        close(client)

        assertNull(LineReader(server).receive())
        listOf(server, listener).forEach { close(it) }
    }

    @Test
    fun test_waitFor_onlyOneSocketHasInput_reportsThatOne() {
        val listener = listenAt("$home/s")
        val quiet = connectTo("$home/s")!!
        val quietServer = acceptOn(listener)!!
        val talking = connectTo("$home/s")!!
        val talkingServer = acceptOn(listener)!!

        writeLine(talking, "hi")
        val ready = waitFor(reading = listOf(quietServer, talkingServer), writing = listOf(quietServer), timeoutMillis = 1000)

        assertEquals(setOf(talkingServer), ready.readable)
        assertEquals(setOf(quietServer), ready.writable)
        listOf(quiet, quietServer, talking, talkingServer, listener).forEach { close(it) }
    }

    @Test
    fun test_waitFor_nothingHappensInTime_reportsNothing() {
        val listener = listenAt("$home/s")

        val ready = waitFor(listOf(listener), timeoutMillis = 10)

        assertTrue(ready.readable.isEmpty())
        close(listener)
    }

    @Test
    fun test_holdLock_alreadyHeld_isRefusedButAnotherPathIsFree() {
        val first = holdLock("$home/lock")

        val second = holdLock("$home/lock")
        val other = holdLock("$home/other")

        assertTrue(first)
        assertFalse(second)
        assertTrue(other)
    }

    @Test
    fun test_environment_ofThisProcess_hasThePath() {
        assertEquals(env("PATH"), environment().first { it.startsWith("PATH=") }.removePrefix("PATH="))
    }
}
