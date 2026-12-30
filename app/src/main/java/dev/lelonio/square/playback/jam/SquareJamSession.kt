package dev.lelonio.square.playback.jam

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

/**
 * Live Group Jam session controller supporting up to [SquareJamModels.MAX_MEMBERS]
 * (10) listeners playing the same song at the same time across any Square backend
 * (Spotify Soloist, librespot, or YouTube Music), either from anywhere via an
 * encrypted WebSocket relay (`wss://...`) or on the same Wi-Fi/hotspot.
 */
object SquareJamSession {

    const val DEFAULT_RELAY_URL = "wss://musicaholic-jam-relay.musicaholic.workers.dev"
    private const val PREFS_NAME = "square_jam"
    private const val KEY_RELAY_URL = "relay_url"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val HEARTBEAT_MS = 800L
    private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    enum class TransportKind { ANYWHERE_RELAY, SAME_WIFI }

    data class PlaybackAdapter(
        val getCurrentTrack: () -> JamTrack?,
        val getPositionMs: () -> Long,
        val isPlaying: () -> Boolean,
        val getSpeed: () -> Float,
        val onLoadTrack: (track: JamTrack, positionMs: Long, play: Boolean) -> Unit,
        val onPlay: () -> Unit,
        val onPause: () -> Unit,
        val onSeek: (positionMs: Long) -> Unit,
    )

    data class UiState(
        val room: JamRoomState? = null,
        val myId: String = "",
        val myName: String = "",
        val mode: TransportKind = TransportKind.ANYWHERE_RELAY,
        val relayUrl: String = DEFAULT_RELAY_URL,
        val roomKeyB64: String? = null,
        val hostIp: String? = null,
        val port: Int = SquareJamModels.DEFAULT_PORT,
        val busy: Boolean = false,
        val error: String? = null,
        val status: String? = null,
    ) {
        val active: Boolean get() = room != null
        val isHost: Boolean get() = room != null && room.hostId == myId
        val inviteLink: String?
            get() {
                val r = room ?: return null
                return when (mode) {
                    TransportKind.ANYWHERE_RELAY -> {
                        val key = roomKeyB64 ?: return null
                        val relay = SquareJamTransport.normalizeRelayUrl(relayUrl) ?: return null
                        SquareJamTransport.Invite.Relay(relay, r.code, key).link
                    }
                    TransportKind.SAME_WIFI -> {
                        val ip = hostIp ?: return null
                        SquareJamTransport.Invite.Lan(ip, port, r.code).link
                    }
                }
            }
        val memberCount: Int get() = room?.members?.size ?: 0
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val random = SecureRandom()
    private val lock = Any()

    private val _state = MutableStateFlow(UiState(myId = UUID.randomUUID().toString()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var lanServer: SquareJamTransport.Server? = null

    @Volatile
    private var lanClient: SquareJamTransport.Client? = null

    @Volatile
    private var relaySocket: SquareJamTransport.RelaySocket? = null

    @Volatile
    private var adapter: PlaybackAdapter? = null

    @Volatile
    private var localSuggestions: List<JamTrack> = emptyList()

    private var heartbeatJob: Job? = null

    @Volatile
    private var clockOffsetMs: Long = 0L

    @Volatile
    private var clockOffsetInitialized: Boolean = false

    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        _state.update {
            it.copy(
                relayUrl = store.getString(KEY_RELAY_URL, "").orEmpty().ifBlank { DEFAULT_RELAY_URL },
                myName = it.myName.ifEmpty { store.getString(KEY_DISPLAY_NAME, "").orEmpty() },
            )
        }
    }

    fun attachAdapter(playbackAdapter: PlaybackAdapter) {
        adapter = playbackAdapter
    }

    fun updateLocalSuggestions(tracks: List<JamTrack>) {
        val trimmed = tracks.distinctBy { it.uri }.take(SquareJamModels.MAX_SUGGESTIONS_PER_MEMBER)
        if (trimmed == localSuggestions) return
        localSuggestions = trimmed
        val cur = _state.value
        val room = cur.room ?: return
        if (cur.isHost) {
            val updated = synchronized(lock) {
                val r = _state.value.room ?: return@synchronized null
                val next = SquareJamReducer.mergeMemberSuggestions(r, cur.myId, trimmed, "Host picks")
                _state.update { it.copy(room = next) }
                next
            }
            if (updated != null) broadcastState(updated)
        } else {
            sendGuestSuggestions(trimmed)
        }
    }

    fun setMode(mode: TransportKind) {
        _state.update { it.copy(mode = mode, error = null) }
    }

    fun setRelayUrl(url: String) {
        _state.update { it.copy(relayUrl = url) }
        prefs?.edit()?.putString(KEY_RELAY_URL, url.trim())?.apply()
    }

    fun startHost(displayName: String, anywhere: Boolean = _state.value.mode == TransportKind.ANYWHERE_RELAY, relayInput: String = _state.value.relayUrl) {
        leaveOrEnd()
        val cleanName = displayName.trim().ifEmpty { "Host" }.take(32)
        prefs?.edit()?.putString(KEY_DISPLAY_NAME, cleanName)?.apply()
        val myId = _state.value.myId.ifEmpty { UUID.randomUUID().toString() }
        val code = generateCode()
        val now = System.currentTimeMillis()
        val current = adapter?.let {
            JamPlayback(
                track = it.getCurrentTrack(),
                positionMs = it.getPositionMs(),
                playing = it.isPlaying(),
                speed = it.getSpeed(),
                updatedAtMs = now,
            )
        } ?: JamPlayback(updatedAtMs = now)

        var initialRoom = SquareJamReducer.createRoom(
            code = code,
            hostId = myId,
            hostName = cleanName,
            nowMs = now,
            initialPlayback = current,
        )
        if (localSuggestions.isNotEmpty()) {
            initialRoom = SquareJamReducer.mergeMemberSuggestions(initialRoom, myId, localSuggestions, "Host picks")
        }

        if (anywhere) {
            val normalizedRelay = SquareJamTransport.normalizeRelayUrl(
                relayInput.ifBlank { DEFAULT_RELAY_URL },
            ) ?: DEFAULT_RELAY_URL
            setRelayUrl(normalizedRelay)
            val keyB64 = SquareJamCrypto.generateKeyB64()
            _state.update {
                it.copy(
                    mode = TransportKind.ANYWHERE_RELAY,
                    relayUrl = normalizedRelay,
                    roomKeyB64 = keyB64,
                    busy = true,
                    error = null,
                    status = "Connecting to relay…",
                    myId = myId,
                    myName = cleanName,
                )
            }
            val rs = SquareJamTransport.RelaySocket(
                relayUrl = normalizedRelay,
                code = code,
                keyB64 = keyB64,
                memberId = myId,
                isHost = true,
                onOpen = {
                    _state.update {
                        it.copy(
                            room = initialRoom,
                            busy = false,
                            error = null,
                            status = "Live from anywhere · max ${SquareJamModels.MAX_MEMBERS} listeners",
                        )
                    }
                    startHostHeartbeat()
                },
                onMessage = { senderId, msg ->
                    when (msg.optString("type")) {
                        "join" -> {
                            val reqName = msg.optString("name", "Listener")
                            val reqCode = msg.optString("code", "")
                            val (accepted, err) = handleHostJoin(senderId, reqName, reqCode)
                            if (!accepted) {
                                relaySocket?.sendSealed(
                                    JSONObject()
                                        .put("type", "error")
                                        .put("message", err ?: "Unable to join Jam"),
                                    toMemberId = senderId,
                                )
                            } else {
                                _state.value.room?.let(::broadcastState)
                            }
                        }
                        "leave" -> handleHostDisconnect(senderId)
                        else -> handleHostMessage(senderId, msg)
                    }
                },
                onPeerLeft = ::handleHostDisconnect,
                onClosed = { reason ->
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    relaySocket = null
                    _state.update {
                        it.copy(room = null, busy = false, status = null, error = reason)
                    }
                },
            )
            relaySocket = rs
            rs.connect()
            return
        }

        val hostIp = SquareJamTransport.localIpv4()
        _state.update {
            it.copy(
                mode = TransportKind.SAME_WIFI,
                busy = true,
                error = null,
                status = null,
                myId = myId,
                myName = cleanName,
                hostIp = hostIp,
                roomKeyB64 = null,
            )
        }
        scope.launch {
            try {
                val srv = SquareJamTransport.Server(
                    preferredPort = SquareJamModels.DEFAULT_PORT,
                    onJoin = ::handleHostJoin,
                    onMessage = ::handleHostMessage,
                    onDisconnect = ::handleHostDisconnect,
                )
                val boundPort = srv.start()
                lanServer = srv
                _state.update {
                    it.copy(
                        room = initialRoom,
                        port = boundPort,
                        busy = false,
                        error = if (hostIp == null) "Connect to Wi-Fi or turn on a hotspot so others can join." else null,
                        status = "Hosting on Wi-Fi · max ${SquareJamModels.MAX_MEMBERS} listeners",
                    )
                }
                startHostHeartbeat()
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        error = e.message ?: "Could not start Jam server",
                    )
                }
            }
        }
    }

    fun joinRoom(inviteText: String, displayName: String) {
        val invite = SquareJamTransport.parseInvite(inviteText)
        if (invite == null) {
            _state.update {
                it.copy(error = "Invalid Jam link or code. Scan QR or paste a square://jam link or IP:CODE.")
            }
            return
        }
        val cleanName = displayName.trim().ifEmpty { "Listener" }.take(32)
        prefs?.edit()?.putString(KEY_DISPLAY_NAME, cleanName)?.apply()
        val myId = _state.value.myId.ifEmpty { UUID.randomUUID().toString() }
        leaveOrEnd()

        when (invite) {
            is SquareJamTransport.Invite.Relay -> {
                _state.update {
                    it.copy(
                        mode = TransportKind.ANYWHERE_RELAY,
                        relayUrl = invite.relayUrl,
                        roomKeyB64 = invite.keyB64,
                        busy = true,
                        error = null,
                        status = "Joining room ${invite.code}…",
                        myId = myId,
                        myName = cleanName,
                    )
                }
                val rs = SquareJamTransport.RelaySocket(
                    relayUrl = invite.relayUrl,
                    code = invite.code,
                    keyB64 = invite.keyB64,
                    memberId = myId,
                    isHost = false,
                    onOpen = {
                        relaySocket?.sendSealed(
                            JSONObject()
                                .put("type", "join")
                                .put("memberId", myId)
                                .put("name", cleanName)
                                .put("code", invite.code),
                        )
                        if (localSuggestions.isNotEmpty()) {
                            sendGuestSuggestions(localSuggestions)
                        }
                    },
                    onMessage = { _, msg -> handleIncomingGuestMessage(msg) },
                    onPeerLeft = {},
                    onClosed = { reason ->
                        relaySocket = null
                        _state.update {
                            it.copy(room = null, busy = false, status = null, error = reason)
                        }
                    },
                )
                relaySocket = rs
                rs.connect()
            }
            is SquareJamTransport.Invite.Lan -> {
                _state.update {
                    it.copy(
                        mode = TransportKind.SAME_WIFI,
                        busy = true,
                        error = null,
                        status = "Joining ${invite.host}…",
                        myId = myId,
                        myName = cleanName,
                        hostIp = invite.host,
                        port = invite.port,
                        roomKeyB64 = null,
                    )
                }
                val cli = SquareJamTransport.Client(
                    onOpen = {
                        if (localSuggestions.isNotEmpty()) {
                            sendGuestSuggestions(localSuggestions)
                        }
                    },
                    onMessage = ::handleIncomingGuestMessage,
                    onClosed = { reason ->
                        lanClient = null
                        _state.update {
                            it.copy(room = null, busy = false, status = null, error = reason)
                        }
                    },
                )
                lanClient = cli
                cli.connect(invite, myId, cleanName)
            }
        }
    }

    fun leaveOrEnd() {
        val wasHost = _state.value.isHost
        heartbeatJob?.cancel()
        heartbeatJob = null
        lanServer?.stop()
        lanServer = null
        if (!wasHost) {
            relaySocket?.sendSealed(JSONObject().put("type", "leave"))
        }
        relaySocket?.close(notifyEnd = wasHost)
        relaySocket = null
        lanClient?.close()
        lanClient = null
        _state.update {
            it.copy(
                room = null,
                roomKeyB64 = null,
                busy = false,
                error = null,
                status = null,
            )
        }
        clockOffsetMs = 0L
        clockOffsetInitialized = false
    }

    /** Immediately broadcasts host playback state on play/pause/track changes. */
    fun notifyLocalPlaybackChanged() {
        val cur = _state.value
        if (!cur.isHost) return
        val currentAdapter = adapter ?: return
        scope.launch {
            val snapshot = withContext(Dispatchers.Main.immediate) {
                JamPlayback(
                    track = currentAdapter.getCurrentTrack(),
                    positionMs = currentAdapter.getPositionMs(),
                    playing = currentAdapter.isPlaying(),
                    speed = currentAdapter.getSpeed(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            val updated = synchronized(lock) {
                val r = _state.value.room ?: return@synchronized null
                val next = SquareJamReducer.updatePlayback(r, r.hostId, snapshot)
                _state.update { it.copy(room = next) }
                next
            }
            if (updated != null) broadcastState(updated)
        }
    }

    fun kickMember(targetId: String) {
        val current = _state.value
        val room = current.room ?: return
        if (!current.isHost) return
        val updated = synchronized(lock) {
            val next = SquareJamReducer.kick(room, current.myId, targetId)
            _state.update { it.copy(room = next) }
            next
        }
        lanServer?.disconnectClient(targetId, "Removed by host")
        relaySocket?.sendSealed(
            JSONObject().put("type", "kicked").put("message", "Removed by host"),
            toMemberId = targetId,
        )
        broadcastState(updated)
    }

    fun setGuestsCanControl(allowed: Boolean) {
        val current = _state.value
        val room = current.room ?: return
        if (!current.isHost) return
        val updated = synchronized(lock) {
            val next = SquareJamReducer.setGuestsCanControl(room, current.myId, allowed)
            _state.update { it.copy(room = next) }
            next
        }
        broadcastState(updated)
    }

    fun addTrackToQueue(track: JamTrack) {
        val current = _state.value
        val room = current.room ?: return
        val item = JamQueueItem(
            entryId = UUID.randomUUID().toString(),
            track = track,
            addedById = current.myId,
            addedByName = current.myName.ifEmpty { "Listener" },
            addedAtMs = System.currentTimeMillis(),
        )
        if (current.isHost) {
            val updated = synchronized(lock) {
                val r = _state.value.room ?: return@synchronized null
                val next = SquareJamReducer.addToQueue(r, item)
                _state.update { it.copy(room = next) }
                next
            }
            if (updated != null) broadcastState(updated)
        } else {
            sendFromGuest(
                JSONObject()
                    .put("type", "queue_add")
                    .put("item", item.toJson()),
            )
        }
    }

    fun removeFromQueue(entryId: String) {
        val current = _state.value
        val room = current.room ?: return
        if (current.isHost) {
            val updated = synchronized(lock) {
                val r = _state.value.room ?: return@synchronized null
                val next = SquareJamReducer.removeFromQueue(r, current.myId, entryId)
                _state.update { it.copy(room = next) }
                next
            }
            if (updated != null) broadcastState(updated)
        } else {
            sendFromGuest(
                JSONObject()
                    .put("type", "queue_remove")
                    .put("entryId", entryId),
            )
        }
    }

    fun requestPlayTrack(track: JamTrack) {
        val current = _state.value
        val room = current.room ?: return
        if (!SquareJamReducer.canControl(room, current.myId)) {
            addTrackToQueue(track)
            return
        }
        val playback = JamPlayback(
            track = track,
            positionMs = 0L,
            playing = true,
            speed = adapter?.getSpeed() ?: 1f,
            updatedAtMs = System.currentTimeMillis(),
        )
        if (current.isHost) {
            applyToLocalAdapter(playback)
            val updated = synchronized(lock) {
                val r = _state.value.room ?: return@synchronized null
                val next = SquareJamReducer.updatePlayback(r, current.myId, playback)
                _state.update { it.copy(room = next) }
                next
            }
            if (updated != null) broadcastState(updated)
        } else {
            sendFromGuest(
                JSONObject()
                    .put("type", "control")
                    .put("playback", playback.toJson()),
            )
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    private fun sendGuestSuggestions(tracks: List<JamTrack>) {
        val arr = JSONArray().apply { tracks.forEach { put(it.toJson()) } }
        sendFromGuest(
            JSONObject()
                .put("type", "my_suggestions")
                .put("tracks", arr),
        )
    }

    private fun sendFromGuest(payload: JSONObject) {
        relaySocket?.sendSealed(payload)
        lanClient?.send(payload)
    }

    private fun startHostHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && (lanServer != null || relaySocket != null)) {
                val currentAdapter = adapter
                val room = _state.value.room
                if (currentAdapter != null && room != null && room.hostId == _state.value.myId) {
                    val snapshot = withContext(Dispatchers.Main.immediate) {
                        JamPlayback(
                            track = currentAdapter.getCurrentTrack(),
                            positionMs = currentAdapter.getPositionMs(),
                            playing = currentAdapter.isPlaying(),
                            speed = currentAdapter.getSpeed(),
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    }
                    val updated = synchronized(lock) {
                        val r = _state.value.room ?: return@synchronized null
                        val next = SquareJamReducer.updatePlayback(r, r.hostId, snapshot)
                        _state.update { it.copy(room = next) }
                        next
                    }
                    if (updated != null) broadcastState(updated)
                }
                delay(HEARTBEAT_MS)
            }
        }
    }

    private fun handleHostJoin(memberId: String, name: String, code: String): Pair<Boolean, String?> {
        val now = System.currentTimeMillis()
        var broadcast: JamRoomState? = null
        val outcome = synchronized(lock) {
            val room = _state.value.room ?: return@synchronized false to "Jam has ended"
            when (val res = SquareJamReducer.join(room, code, memberId, name, now)) {
                is SquareJamReducer.JoinResult.Joined -> {
                    _state.update { it.copy(room = res.room) }
                    broadcast = res.room
                    true to null
                }
                is SquareJamReducer.JoinResult.Rejected -> {
                    val msg = when (res.reason) {
                        JamJoinError.ROOM_FULL -> "This Jam is full (${SquareJamModels.MAX_MEMBERS}/${SquareJamModels.MAX_MEMBERS})."
                        JamJoinError.INVALID_CODE -> "Wrong Jam code."
                        JamJoinError.EMPTY_NAME -> "Please enter a name to join."
                    }
                    false to msg
                }
            }
        }
        broadcast?.let(::broadcastState)
        return outcome
    }

    private fun handleHostMessage(memberId: String, msg: JSONObject) {
        val updated: JamRoomState? = synchronized(lock) {
            val room = _state.value.room ?: return@synchronized null
            val next = when (msg.optString("type")) {
                "control" -> {
                    val pb = msg.optJSONObject("playback")?.let(JamPlayback::fromJson) ?: return@synchronized null
                    if (!SquareJamReducer.canControl(room, memberId)) return@synchronized null
                    applyToLocalAdapter(pb)
                    SquareJamReducer.updatePlayback(room, memberId, pb)
                }
                "queue_add" -> {
                    val item = msg.optJSONObject("item")?.let(JamQueueItem::fromJson) ?: return@synchronized null
                    SquareJamReducer.addToQueue(room, item.copy(addedById = memberId))
                }
                "queue_remove" -> {
                    val entryId = msg.optString("entryId").takeIf(String::isNotBlank) ?: return@synchronized null
                    SquareJamReducer.removeFromQueue(room, memberId, entryId)
                }
                "my_suggestions" -> {
                    val arr = msg.optJSONArray("tracks") ?: return@synchronized null
                    val tracks = (0 until arr.length()).mapNotNull { i ->
                        runCatching { JamTrack.fromJson(arr.getJSONObject(i)) }.getOrNull()
                    }
                    val senderName = room.members.firstOrNull { it.id == memberId }?.name ?: "Member"
                    SquareJamReducer.mergeMemberSuggestions(room, memberId, tracks, "$senderName's picks")
                }
                else -> return@synchronized null
            }
            _state.update { it.copy(room = next) }
            next
        }
        updated?.let(::broadcastState)
    }

    private fun handleHostDisconnect(memberId: String) {
        val updated = synchronized(lock) {
            val room = _state.value.room ?: return@synchronized null
            when (val res = SquareJamReducer.leave(room, memberId)) {
                is SquareJamReducer.LeaveResult.Updated -> {
                    _state.update { it.copy(room = res.room) }
                    res.room
                }
                SquareJamReducer.LeaveResult.RoomEnded -> null
            }
        }
        updated?.let(::broadcastState)
    }

    private fun handleIncomingGuestMessage(msg: JSONObject) {
        when (msg.optString("type")) {
            "error", "kicked" -> {
                val reason = msg.optString("message").ifEmpty { "Removed from Jam" }
                relaySocket?.close(notifyEnd = false)
                relaySocket = null
                lanClient?.close()
                lanClient = null
                _state.update {
                    it.copy(room = null, busy = false, status = null, error = reason)
                }
            }
            "ended" -> {
                relaySocket?.close(notifyEnd = false)
                relaySocket = null
                lanClient?.close()
                lanClient = null
                _state.update {
                    it.copy(room = null, busy = false, status = null, error = "Host ended the Jam")
                }
            }
            "state" -> {
                val room = runCatching { JamRoomState.fromJson(msg.getJSONObject("room")) }.getOrNull() ?: return
                val sentAt = msg.optLong("sentAtMs", 0L)
                if (sentAt > 0L) {
                    val sampleOffset = System.currentTimeMillis() - sentAt
                    clockOffsetMs = if (!clockOffsetInitialized) {
                        clockOffsetInitialized = true
                        sampleOffset
                    } else {
                        ((clockOffsetMs * 4L) + sampleOffset) / 5L
                    }
                }
                _state.update {
                    it.copy(
                        room = room,
                        busy = false,
                        error = null,
                        status = "Synced with host",
                    )
                }
                applyToLocalAdapter(room.playback)
            }
        }
    }

    private fun broadcastState(room: JamRoomState) {
        val payload = JSONObject()
            .put("type", "state")
            .put("sentAtMs", System.currentTimeMillis())
            .put("room", room.toJson())
        lanServer?.broadcast(payload)
        relaySocket?.sendSealed(payload)
    }

    private fun applyToLocalAdapter(playback: JamPlayback) {
        val currentAdapter = adapter ?: return
        val oneWayMs = if (_state.value.mode == TransportKind.ANYWHERE_RELAY) 120L else 25L
        mainScope.launch {
            val now = System.currentTimeMillis() - clockOffsetMs
            when (
                val action = JamSyncClock.decide(
                    localTrackUri = currentAdapter.getCurrentTrack()?.uri,
                    localPlaying = currentAdapter.isPlaying(),
                    localPositionMs = currentAdapter.getPositionMs(),
                    target = playback,
                    nowMs = now,
                    estimatedOneWayMs = oneWayMs,
                )
            ) {
                JamSyncClock.SyncAction.None -> Unit
                is JamSyncClock.SyncAction.Load -> currentAdapter.onLoadTrack(action.track, action.positionMs, action.playing)
                is JamSyncClock.SyncAction.Seek -> currentAdapter.onSeek(action.positionMs)
                JamSyncClock.SyncAction.Play -> currentAdapter.onPlay()
                JamSyncClock.SyncAction.Pause -> currentAdapter.onPause()
            }
        }
    }

    private fun generateCode(): String = buildString(6) {
        repeat(6) { append(CODE_CHARS[random.nextInt(CODE_CHARS.length)]) }
    }
}
