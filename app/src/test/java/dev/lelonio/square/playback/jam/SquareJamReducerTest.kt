package dev.lelonio.square.playback.jam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SquareJamReducerTest {

    private fun track(id: String, durationMs: Long = 180_000L) = JamTrack(
        uri = "spotify:track:$id",
        title = "Track $id",
        artist = "Artist $id",
        album = "Album $id",
        durationMs = durationMs,
    )

    @Test
    fun allowsExactlyTenMembersAndRejectsEleventh() {
        var room = SquareJamReducer.createRoom("ab-12 cd", "host", "Host", nowMs = 1_000L)
        assertEquals("AB12CD", room.code)
        assertEquals(1, room.members.size)

        // Guests 2..10 join successfully.
        for (i in 2..SquareJamModels.MAX_MEMBERS) {
            val res = SquareJamReducer.join(room, "ab12cd", "guest-$i", "Guest $i", nowMs = 1_000L + i)
            assertTrue("Expected guest $i to join", res is SquareJamReducer.JoinResult.Joined)
            room = (res as SquareJamReducer.JoinResult.Joined).room
        }
        assertEquals(10, room.members.size)
        assertTrue(room.isFull)

        // 11th listener is rejected as ROOM_FULL.
        val overflow = SquareJamReducer.join(room, "AB12CD", "guest-11", "Guest 11", nowMs = 2_000L)
        assertEquals(SquareJamReducer.JoinResult.Rejected(JamJoinError.ROOM_FULL), overflow)

        // Rejoining an existing member succeeds and keeps count at 10.
        val rejoin = SquareJamReducer.join(room, "AB12CD", "guest-3", "Renamed 3", nowMs = 2_001L)
        assertTrue(rejoin is SquareJamReducer.JoinResult.Joined)
        val afterRejoin = (rejoin as SquareJamReducer.JoinResult.Joined).room
        assertEquals(10, afterRejoin.members.size)
        assertEquals("Renamed 3", afterRejoin.members.first { it.id == "guest-3" }.name)
    }

    @Test
    fun rejectsWrongCodeAndEmptyName() {
        val room = SquareJamReducer.createRoom("SQ99AA", "host", "Host", nowMs = 0L)
        assertEquals(
            SquareJamReducer.JoinResult.Rejected(JamJoinError.INVALID_CODE),
            SquareJamReducer.join(room, "WRONG1", "g1", "Maya", 1L),
        )
        assertEquals(
            SquareJamReducer.JoinResult.Rejected(JamJoinError.EMPTY_NAME),
            SquareJamReducer.join(room, "SQ99AA", "g1", "   ", 1L),
        )
    }

    @Test
    fun hostCanKickAndLeavingEndsRoomOnlyForHost() {
        var room = SquareJamReducer.createRoom("SQ11BB", "host", "Host", 0L)
        room = (SquareJamReducer.join(room, "SQ11BB", "g1", "Aarav", 1L) as SquareJamReducer.JoinResult.Joined).room
        room = (SquareJamReducer.join(room, "SQ11BB", "g2", "Maya", 2L) as SquareJamReducer.JoinResult.Joined).room

        // Guest cannot kick another guest or host.
        assertEquals(3, SquareJamReducer.kick(room, "g1", "g2").members.size)
        assertEquals(3, SquareJamReducer.kick(room, "g1", "host").members.size)

        // Host can kick a guest.
        room = SquareJamReducer.kick(room, "host", "g1")
        assertEquals(listOf("host", "g2"), room.members.map { it.id })

        // Guest leaving keeps room alive; host leaving ends it.
        val afterGuest = SquareJamReducer.leave(room, "g2")
        assertTrue(afterGuest is SquareJamReducer.LeaveResult.Updated)
        assertEquals(1, (afterGuest as SquareJamReducer.LeaveResult.Updated).room.members.size)
        assertEquals(SquareJamReducer.LeaveResult.RoomEnded, SquareJamReducer.leave(room, "host"))
    }

    @Test
    fun respectsGuestControlPermissionAndQueueOwnership() {
        var room = SquareJamReducer.createRoom("SQ22CC", "host", "Host", 0L)
        room = (SquareJamReducer.join(room, "SQ22CC", "g1", "Aarav", 1L) as SquareJamReducer.JoinResult.Joined).room
        room = (SquareJamReducer.join(room, "SQ22CC", "g2", "Maya", 2L) as SquareJamReducer.JoinResult.Joined).room

        val targetPlayback = JamPlayback(track("1"), positionMs = 10_000L, playing = true, updatedAtMs = 5_000L)
        // Guests blocked by default.
        assertNull(SquareJamReducer.updatePlayback(room, "g1", targetPlayback).playback.track)

        // Host enables guest controls.
        room = SquareJamReducer.setGuestsCanControl(room, "host", true)
        assertEquals("spotify:track:1", SquareJamReducer.updatePlayback(room, "g1", targetPlayback).playback.track?.uri)

        // Queue add/remove enforces creator or host ownership.
        val item = JamQueueItem("e1", track("2"), "g1", "Aarav", 10L)
        room = SquareJamReducer.addToQueue(room, item)
        assertEquals(1, room.queue.size)
        assertEquals(1, SquareJamReducer.removeFromQueue(room, "g2", "e1").queue.size)
        assertEquals(0, SquareJamReducer.removeFromQueue(room, "g1", "e1").queue.size)
    }

    @Test
    fun interleavesSuggestionsAcrossEveryoneInJam() {
        var room = SquareJamReducer.createRoom("SQ33DD", "host", "Host", 0L)
        room = (SquareJamReducer.join(room, "SQ33DD", "g1", "Aarav", 1L) as SquareJamReducer.JoinResult.Joined).room
        room = (SquareJamReducer.join(room, "SQ33DD", "g2", "Maya", 2L) as SquareJamReducer.JoinResult.Joined).room

        room = SquareJamReducer.mergeMemberSuggestions(room, "host", listOf(track("h1"), track("h2")))
        room = SquareJamReducer.mergeMemberSuggestions(room, "g1", listOf(track("a1"), track("a2")))
        room = SquareJamReducer.mergeMemberSuggestions(room, "g2", listOf(track("m1"), track("m2")))

        assertEquals(
            listOf("host", "g1", "g2", "host", "g1", "g2"),
            room.suggestions.map { it.suggestedById },
        )
        assertEquals(
            listOf("h1", "a1", "m1", "h2", "a2", "m2").map { "spotify:track:$it" },
            room.suggestions.map { it.track.uri },
        )

        // Leaving prunes that member's suggestions cleanly.
        val afterLeave = (SquareJamReducer.leave(room, "g1") as SquareJamReducer.LeaveResult.Updated).room
        assertFalse(afterLeave.suggestions.any { it.suggestedById == "g1" })
    }

    @Test
    fun syncClockComputesDriftAndActions() {
        val song = track("sync", durationMs = 120_000L)
        val target = JamPlayback(
            track = song,
            positionMs = 30_000L,
            playing = true,
            speed = 1f,
            updatedAtMs = 10_000L,
        )

        assertEquals(32_000L, JamSyncClock.computeTargetPositionMs(target, nowMs = 12_000L))
        assertEquals(
            JamSyncClock.SyncAction.None,
            JamSyncClock.decide(song.uri, true, 31_850L, target, nowMs = 12_000L),
        )
        assertEquals(
            JamSyncClock.SyncAction.Seek(32_000L),
            JamSyncClock.decide(song.uri, true, 30_000L, target, nowMs = 12_000L),
        )
        assertEquals(
            JamSyncClock.SyncAction.Load(song, 32_000L, true),
            JamSyncClock.decide("spotify:track:other", true, 5_000L, target, nowMs = 12_000L),
        )
        assertEquals(
            JamSyncClock.SyncAction.Pause,
            JamSyncClock.decide(song.uri, true, 30_000L, target.copy(playing = false), nowMs = 12_000L),
        )
    }

    @Test
    fun encryptsDecryptsAndParsesLanAndRelayInvites() {
        val key = SquareJamCrypto.generateKeyB64()
        assertTrue(SquareJamCrypto.isValidKey(key))
        val sealed = SquareJamCrypto.encrypt(key, "{\"hello\":\"world\"}")
        assertEquals("{\"hello\":\"world\"}", SquareJamCrypto.decrypt(key, sealed))
        val wrongKey = SquareJamCrypto.generateKeyB64()
        assertNull(SquareJamCrypto.decrypt(wrongKey, sealed))

        val relayInvite = SquareJamTransport.Invite.Relay(
            relayUrl = "wss://jam-relay.example.workers.dev",
            code = "AB12CD",
            keyB64 = key,
        )
        val parsedRelay = SquareJamTransport.parseInvite(relayInvite.link)
        assertEquals(relayInvite, parsedRelay)

        val parsedLan = SquareJamTransport.parseInvite("musicaholic://jam?host=192.168.1.42&port=47120&code=ab-12cd")
        assertEquals(SquareJamTransport.Invite.Lan("192.168.1.42", 47120, "AB12CD"), parsedLan)

        val parsedShort = SquareJamTransport.parseInvite("10.0.0.5:QWER99")
        assertEquals(SquareJamTransport.Invite.Lan("10.0.0.5", SquareJamModels.DEFAULT_PORT, "QWER99"), parsedShort)
        assertNull(SquareJamTransport.parseInvite("not-an-invite"))

        var room = SquareJamReducer.createRoom("AB12CD", "host", "Host", 100L)
        room = SquareJamReducer.addToQueue(room, JamQueueItem("e1", track("99"), "host", "Host", 101L))
        room = SquareJamReducer.mergeMemberSuggestions(room, "host", listOf(track("s1")))
        val roundTripped = JamRoomState.fromJson(room.toJson())
        assertEquals(room, roundTripped)
    }
}
