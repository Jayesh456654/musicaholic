package dev.lelonio.square.playback.jam

import kotlin.math.abs

/**
 * Pure state transitions and playback drift math for a Group Jam room.
 *
 * Kept free of Android dependencies so every invariant — especially the
 * 10-member cap, host permissions, suggestion interleaving, and sync thresholds
 * — is directly unit-tested.
 */
object SquareJamReducer {

    sealed interface JoinResult {
        data class Joined(val room: JamRoomState) : JoinResult
        data class Rejected(val reason: JamJoinError) : JoinResult
    }

    sealed interface LeaveResult {
        data class Updated(val room: JamRoomState) : LeaveResult
        data object RoomEnded : LeaveResult
    }

    fun createRoom(
        code: String,
        hostId: String,
        hostName: String,
        nowMs: Long,
        initialPlayback: JamPlayback = JamPlayback(updatedAtMs = nowMs),
    ): JamRoomState = JamRoomState(
        code = normalizeCode(code),
        hostId = hostId,
        members = listOf(
            JamMember(
                id = hostId,
                name = hostName.trim().ifEmpty { "Host" }.take(32),
                isHost = true,
                joinedAtMs = nowMs,
            ),
        ),
        playback = initialPlayback,
        queue = emptyList(),
        suggestions = emptyList(),
        guestsCanControl = false,
        revision = 1L,
    )

    fun join(
        room: JamRoomState,
        code: String,
        memberId: String,
        name: String,
        nowMs: Long,
    ): JoinResult {
        if (normalizeCode(code) != normalizeCode(room.code)) {
            return JoinResult.Rejected(JamJoinError.INVALID_CODE)
        }
        val cleanName = name.trim().take(32)
        if (cleanName.isEmpty()) {
            return JoinResult.Rejected(JamJoinError.EMPTY_NAME)
        }
        // Rejoining with the same member ID updates the entry instead of taking a new seat.
        val existingIndex = room.members.indexOfFirst { it.id == memberId }
        if (existingIndex >= 0) {
            val updated = room.members.toMutableList()
            val prev = updated[existingIndex]
            updated[existingIndex] = prev.copy(name = cleanName)
            val updatedSuggestions = room.suggestions.map {
                if (it.suggestedById == memberId) it.copy(suggestedByName = cleanName) else it
            }
            return JoinResult.Joined(
                room.copy(
                    members = updated,
                    suggestions = updatedSuggestions,
                    revision = room.revision + 1L,
                ),
            )
        }
        if (room.members.size >= SquareJamModels.MAX_MEMBERS) {
            return JoinResult.Rejected(JamJoinError.ROOM_FULL)
        }
        val member = JamMember(
            id = memberId,
            name = cleanName,
            isHost = false,
            joinedAtMs = nowMs,
        )
        return JoinResult.Joined(
            room.copy(
                members = room.members + member,
                revision = room.revision + 1L,
            ),
        )
    }

    fun leave(room: JamRoomState, memberId: String): LeaveResult {
        if (memberId == room.hostId) return LeaveResult.RoomEnded
        val next = room.members.filterNot { it.id == memberId }
        if (next.size == room.members.size) return LeaveResult.Updated(room)
        return LeaveResult.Updated(
            room.copy(
                members = next,
                suggestions = room.suggestions.filterNot { it.suggestedById == memberId },
                revision = room.revision + 1L,
            ),
        )
    }

    fun kick(room: JamRoomState, actorId: String, targetId: String): JamRoomState {
        if (actorId != room.hostId || targetId == room.hostId) return room
        val next = room.members.filterNot { it.id == targetId }
        if (next.size == room.members.size) return room
        return room.copy(
            members = next,
            suggestions = room.suggestions.filterNot { it.suggestedById == targetId },
            revision = room.revision + 1L,
        )
    }

    fun setGuestsCanControl(room: JamRoomState, actorId: String, allowed: Boolean): JamRoomState {
        if (actorId != room.hostId || room.guestsCanControl == allowed) return room
        return room.copy(guestsCanControl = allowed, revision = room.revision + 1L)
    }

    fun canControl(room: JamRoomState, actorId: String): Boolean =
        actorId == room.hostId || (room.guestsCanControl && room.members.any { it.id == actorId })

    fun updatePlayback(room: JamRoomState, actorId: String, playback: JamPlayback): JamRoomState {
        if (!canControl(room, actorId)) return room
        return room.copy(playback = playback, revision = room.revision + 1L)
    }

    fun addToQueue(room: JamRoomState, item: JamQueueItem): JamRoomState {
        if (room.members.none { it.id == item.addedById }) return room
        if (room.queue.size >= SquareJamModels.MAX_QUEUE_SIZE) return room
        return room.copy(queue = room.queue + item, revision = room.revision + 1L)
    }

    fun removeFromQueue(room: JamRoomState, actorId: String, entryId: String): JamRoomState {
        val target = room.queue.firstOrNull { it.entryId == entryId } ?: return room
        val allowed = actorId == room.hostId || target.addedById == actorId
        if (!allowed) return room
        return room.copy(
            queue = room.queue.filterNot { it.entryId == entryId },
            revision = room.revision + 1L,
        )
    }

    fun popNextQueueItem(room: JamRoomState, actorId: String): Pair<JamRoomState, JamQueueItem?> {
        if (!canControl(room, actorId) || room.queue.isEmpty()) return room to null
        val first = room.queue.first()
        return room.copy(
            queue = room.queue.drop(1),
            revision = room.revision + 1L,
        ) to first
    }

    /**
     * Updates [memberId]'s suggested tracks and interleaves suggestions across
     * all active room members round-robin so everyone's taste appears in the carousel.
     */
    fun mergeMemberSuggestions(
        room: JamRoomState,
        memberId: String,
        tracks: List<JamTrack>,
        sourceLabel: String = "",
    ): JamRoomState {
        val member = room.members.firstOrNull { it.id == memberId } ?: return room
        val byMember = room.suggestions
            .filter { it.suggestedById != memberId }
            .groupBy { it.suggestedById }
            .toMutableMap()

        val fresh = tracks
            .distinctBy { it.uri }
            .take(SquareJamModels.MAX_SUGGESTIONS_PER_MEMBER)
            .map { track ->
                JamSuggestion(
                    track = track,
                    suggestedById = member.id,
                    suggestedByName = member.name,
                    sourceLabel = sourceLabel,
                )
            }
        if (fresh.isNotEmpty()) {
            byMember[member.id] = fresh
        }

        val orderedMemberLists = room.members.mapNotNull { m -> byMember[m.id] }
        val interleaved = mutableListOf<JamSuggestion>()
        val seenUris = HashSet<String>()
        var round = 0
        while (interleaved.size < SquareJamModels.MAX_ROOM_SUGGESTIONS) {
            var addedInRound = false
            for (list in orderedMemberLists) {
                if (round < list.size) {
                    val item = list[round]
                    if (seenUris.add(item.track.uri)) {
                        interleaved += item
                        if (interleaved.size >= SquareJamModels.MAX_ROOM_SUGGESTIONS) break
                    }
                    addedInRound = true
                }
            }
            if (!addedInRound) break
            round++
        }

        if (interleaved == room.suggestions) return room
        return room.copy(suggestions = interleaved, revision = room.revision + 1L)
    }

    fun normalizeCode(code: String): String =
        code.trim().uppercase().replace("-", "").replace(" ", "")
}

/**
 * Keeps guests playing the same song at the same moment without jittery seeks.
 */
object JamSyncClock {
    /** Ignore tiny differences below this so playback stays tight without stuttering. */
    const val DRIFT_THRESHOLD_MS = 300L

    sealed interface SyncAction {
        data object None : SyncAction
        data class Load(val track: JamTrack, val positionMs: Long, val playing: Boolean) : SyncAction
        data class Seek(val positionMs: Long) : SyncAction
        data object Play : SyncAction
        data object Pause : SyncAction
    }

    /**
     * Expected playback position right now, advancing by elapsed wall clock
     * (scaled by [JamPlayback.speed]) while playing.
     */
    fun computeTargetPositionMs(
        playback: JamPlayback,
        nowMs: Long,
        estimatedOneWayMs: Long = 0L,
    ): Long {
        val raw = if (playback.playing && playback.updatedAtMs > 0L) {
            val elapsed = (nowMs - playback.updatedAtMs + estimatedOneWayMs).coerceAtLeast(0L)
            playback.positionMs + (elapsed * playback.speed).toLong()
        } else {
            playback.positionMs
        }
        val max = playback.track?.durationMs ?: 0L
        return if (max > 0L) raw.coerceIn(0L, max) else raw.coerceAtLeast(0L)
    }

    fun decide(
        localTrackUri: String?,
        localPlaying: Boolean,
        localPositionMs: Long,
        target: JamPlayback,
        nowMs: Long,
        estimatedOneWayMs: Long = 0L,
    ): SyncAction {
        val track = target.track ?: return if (localPlaying) SyncAction.Pause else SyncAction.None
        val targetPos = computeTargetPositionMs(target, nowMs, estimatedOneWayMs)
        if (track.uri != localTrackUri) {
            return SyncAction.Load(track, targetPos, target.playing)
        }
        if (target.playing && !localPlaying) {
            return if (abs(targetPos - localPositionMs) >= DRIFT_THRESHOLD_MS) {
                SyncAction.Load(track, targetPos, true)
            } else {
                SyncAction.Play
            }
        }
        if (!target.playing && localPlaying) {
            return SyncAction.Pause
        }
        if (abs(targetPos - localPositionMs) >= DRIFT_THRESHOLD_MS) {
            return SyncAction.Seek(targetPos)
        }
        return SyncAction.None
    }
}
