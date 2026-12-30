package dev.lelonio.square.playback.jam

import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared data model and JSON codec for Group Jam rooms.
 *
 * A Group Jam lets up to [MAX_MEMBERS] people listen to the same song at the
 * same time across Spotify (Soloist & librespot) and YouTube Music, either
 * on the same Wi-Fi/hotspot or from anywhere via an encrypted WebSocket relay.
 */
object SquareJamModels {
    const val MAX_MEMBERS = 10
    const val MAX_QUEUE_SIZE = 100
    const val MAX_SUGGESTIONS_PER_MEMBER = 6
    const val MAX_ROOM_SUGGESTIONS = 30
    const val DEFAULT_PORT = 47120
    const val MAX_FRAME_BYTES = 262_144
    const val INVITE_SCHEME = "musicaholic://jam"
}

enum class JamJoinError {
    ROOM_FULL,
    INVALID_CODE,
    EMPTY_NAME,
}

data class JamMember(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val joinedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("isHost", isHost)
        .put("joinedAtMs", joinedAtMs)

    companion object {
        fun fromJson(json: JSONObject): JamMember = JamMember(
            id = json.getString("id"),
            name = json.optString("name", "Listener"),
            isHost = json.optBoolean("isHost", false),
            joinedAtMs = json.optLong("joinedAtMs", 0L),
        )
    }
}

data class JamTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val explicit: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("uri", uri)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("artworkUrl", artworkUrl ?: JSONObject.NULL)
        .put("durationMs", durationMs)
        .put("explicit", explicit)

    companion object {
        fun fromJson(json: JSONObject): JamTrack = JamTrack(
            uri = json.getString("uri"),
            title = json.optString("title", ""),
            artist = json.optString("artist", ""),
            album = json.optString("album", ""),
            artworkUrl = json.optString("artworkUrl").takeIf { it.isNotEmpty() && it != "null" },
            durationMs = json.optLong("durationMs", 0L),
            explicit = json.optBoolean("explicit", false),
        )
    }
}

data class JamQueueItem(
    val entryId: String,
    val track: JamTrack,
    val addedById: String,
    val addedByName: String,
    val addedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("entryId", entryId)
        .put("track", track.toJson())
        .put("addedById", addedById)
        .put("addedByName", addedByName)
        .put("addedAtMs", addedAtMs)

    companion object {
        fun fromJson(json: JSONObject): JamQueueItem = JamQueueItem(
            entryId = json.getString("entryId"),
            track = JamTrack.fromJson(json.getJSONObject("track")),
            addedById = json.optString("addedById", ""),
            addedByName = json.optString("addedByName", "Listener"),
            addedAtMs = json.optLong("addedAtMs", 0L),
        )
    }
}

data class JamSuggestion(
    val track: JamTrack,
    val suggestedById: String,
    val suggestedByName: String,
    val sourceLabel: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("track", track.toJson())
        .put("suggestedById", suggestedById)
        .put("suggestedByName", suggestedByName)
        .put("sourceLabel", sourceLabel)

    companion object {
        fun fromJson(json: JSONObject): JamSuggestion = JamSuggestion(
            track = JamTrack.fromJson(json.getJSONObject("track")),
            suggestedById = json.optString("suggestedById", ""),
            suggestedByName = json.optString("suggestedByName", "Listener"),
            sourceLabel = json.optString("sourceLabel", ""),
        )
    }
}

data class JamPlayback(
    val track: JamTrack? = null,
    val positionMs: Long = 0L,
    val playing: Boolean = false,
    val speed: Float = 1f,
    /** Wall-clock ms (on host) when [positionMs] was captured. */
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("track", track?.toJson() ?: JSONObject.NULL)
        .put("positionMs", positionMs)
        .put("playing", playing)
        .put("speed", speed.toDouble())
        .put("updatedAtMs", updatedAtMs)

    companion object {
        fun fromJson(json: JSONObject): JamPlayback = JamPlayback(
            track = json.optJSONObject("track")?.let(JamTrack::fromJson),
            positionMs = json.optLong("positionMs", 0L).coerceAtLeast(0L),
            playing = json.optBoolean("playing", false),
            speed = json.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f),
            updatedAtMs = json.optLong("updatedAtMs", 0L),
        )
    }
}

data class JamRoomState(
    val code: String,
    val hostId: String,
    val members: List<JamMember>,
    val playback: JamPlayback = JamPlayback(),
    val queue: List<JamQueueItem> = emptyList(),
    val suggestions: List<JamSuggestion> = emptyList(),
    val guestsCanControl: Boolean = false,
    val revision: Long = 0L,
) {
    val isFull: Boolean get() = members.size >= SquareJamModels.MAX_MEMBERS

    fun toJson(): JSONObject = JSONObject()
        .put("code", code)
        .put("hostId", hostId)
        .put("members", JSONArray().apply { members.forEach { put(it.toJson()) } })
        .put("playback", playback.toJson())
        .put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        .put("suggestions", JSONArray().apply { suggestions.forEach { put(it.toJson()) } })
        .put("guestsCanControl", guestsCanControl)
        .put("revision", revision)

    companion object {
        fun fromJson(json: JSONObject): JamRoomState {
            val membersArray = json.optJSONArray("members") ?: JSONArray()
            val members = (0 until membersArray.length()).map { i ->
                JamMember.fromJson(membersArray.getJSONObject(i))
            }
            val queueArray = json.optJSONArray("queue") ?: JSONArray()
            val queue = (0 until queueArray.length()).map { i ->
                JamQueueItem.fromJson(queueArray.getJSONObject(i))
            }
            val suggestionsArray = json.optJSONArray("suggestions") ?: JSONArray()
            val suggestions = (0 until suggestionsArray.length()).map { i ->
                JamSuggestion.fromJson(suggestionsArray.getJSONObject(i))
            }
            return JamRoomState(
                code = json.getString("code"),
                hostId = json.getString("hostId"),
                members = members,
                playback = json.optJSONObject("playback")?.let(JamPlayback::fromJson) ?: JamPlayback(),
                queue = queue,
                suggestions = suggestions,
                guestsCanControl = json.optBoolean("guestsCanControl", false),
                revision = json.optLong("revision", 0L),
            )
        }
    }
}
