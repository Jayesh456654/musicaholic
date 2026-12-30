package dev.lelonio.square.playback.jam

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dual transport for Group Jam rooms:
 * 1. **Anywhere (WebSocket Relay):** Connects over `wss://` (with AES-128-GCM
 *    end-to-end room encryption) so up to 10 people can join from any network.
 * 2. **Same Wi-Fi / Hotspot (LAN TCP):** Direct local socket with zero server setup.
 */
object SquareJamTransport {
    private const val TAG = "SquareJamNet"

    sealed interface Invite {
        val code: String
        val link: String

        data class Lan(
            val host: String,
            val port: Int,
            override val code: String,
        ) : Invite {
            override val link: String
                get() {
                    val encHost = URLEncoder.encode(host, "UTF-8")
                    val encCode = URLEncoder.encode(code, "UTF-8")
                    return "${SquareJamModels.INVITE_SCHEME}?host=$encHost&port=$port&code=$encCode"
                }
        }

        data class Relay(
            val relayUrl: String,
            override val code: String,
            val keyB64: String,
        ) : Invite {
            override val link: String
                get() {
                    val encRelay = URLEncoder.encode(relayUrl, "UTF-8")
                    val encCode = URLEncoder.encode(code, "UTF-8")
                    val encKey = URLEncoder.encode(keyB64, "UTF-8")
                    return "${SquareJamModels.INVITE_SCHEME}?relay=$encRelay&code=$encCode&k=$encKey"
                }
        }
    }

    fun normalizeRelayUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.trimEnd('/') ?: return null
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("wss://", ignoreCase = true) ||
                trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> "wss://${trimmed.substring(8)}"
            trimmed.startsWith("http://", ignoreCase = true) -> "ws://${trimmed.substring(7)}"
            else -> "wss://$trimmed"
        }
    }

    /**
     * Parses a Jam invite from:
     * - `square://jam?relay=wss://...&code=AB12CD&k=...`
     * - `square://jam?host=192.168.1.10&port=47120&code=AB12CD`
     * - `192.168.1.10:47120:AB12CD`
     * - `192.168.1.10:AB12CD`
     */
    fun parseInvite(raw: String?): Invite? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        if (text.startsWith(SquareJamModels.INVITE_SCHEME, ignoreCase = true)) {
            val query = text.substringAfter('?', "")
            if (query.isEmpty()) return null
            val params = query.split('&').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                k to v
            }.toMap()
            val code = params["code"]?.let(SquareJamReducer::normalizeCode)?.takeIf { it.length >= 4 } ?: return null

            val relay = normalizeRelayUrl(params["relay"])
            val key = params["k"]?.takeIf(SquareJamCrypto::isValidKey)
            if (relay != null && key != null) {
                return Invite.Relay(relay, code, key)
            }

            val host = params["host"]?.takeIf(String::isNotBlank) ?: return null
            val port = params["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: SquareJamModels.DEFAULT_PORT
            return Invite.Lan(host, port, code)
        }

        val parts = text.split(':')
        return when (parts.size) {
            3 -> {
                val host = parts[0].trim().takeIf(String::isNotEmpty) ?: return null
                val port = parts[1].trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                val code = SquareJamReducer.normalizeCode(parts[2]).takeIf { it.length >= 4 } ?: return null
                Invite.Lan(host, port, code)
            }
            2 -> {
                val host = parts[0].trim().takeIf(String::isNotEmpty) ?: return null
                val code = SquareJamReducer.normalizeCode(parts[1]).takeIf { it.length >= 4 } ?: return null
                Invite.Lan(host, SquareJamModels.DEFAULT_PORT, code)
            }
            else -> null
        }
    }

    /** Best local non-loopback IPv4 address for sharing on Wi-Fi or hotspot. */
    fun localIpv4(): String? = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
        val candidates = mutableListOf<String>()
        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement()
            if (!nif.isUp || nif.isLoopback) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    candidates += addr.hostAddress.orEmpty()
                }
            }
        }
        candidates.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
            ?: candidates.firstOrNull()
    }.getOrNull()

    fun writeFrame(out: DataOutputStream, payload: JSONObject) {
        val bytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= SquareJamModels.MAX_FRAME_BYTES) { "Jam frame too large" }
        synchronized(out) {
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    fun readFrame(input: DataInputStream): JSONObject? {
        val length = input.readInt()
        if (length <= 0 || length > SquareJamModels.MAX_FRAME_BYTES) return null
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return JSONObject(String(bytes, StandardCharsets.UTF_8))
    }

    /**
     * WebSocket relay client supporting both Host and Guest roles with E2EE
     * AES-GCM message sealing so anyone can join from anywhere.
     */
    class RelaySocket(
        private val relayUrl: String,
        private val code: String,
        private val keyB64: String,
        private val memberId: String,
        private val isHost: Boolean,
        private val onOpen: () -> Unit,
        private val onMessage: (senderId: String, msg: JSONObject) -> Unit,
        private val onPeerLeft: (peerId: String) -> Unit,
        private val onClosed: (reason: String?) -> Unit,
    ) {
        private val closed = AtomicBoolean(false)
        private val http = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        private var ws: WebSocket? = null

        fun connect() {
            val role = if (isHost) "host" else "guest"
            val encCode = URLEncoder.encode(code, "UTF-8")
            val encId = URLEncoder.encode(memberId, "UTF-8")
            val url = "$relayUrl/room/$encCode?role=$role&id=$encId"
            val request = Request.Builder().url(url).build()
            ws = http.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (!closed.get()) onOpen()
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (closed.get()) return
                        val envelope = runCatching { JSONObject(text) }.getOrNull() ?: return
                        when (envelope.optString("kind")) {
                            "peer_left" -> {
                                val peerId = envelope.optString("id").takeIf(String::isNotBlank) ?: return
                                onPeerLeft(peerId)
                                return
                            }
                            "relay_error" -> {
                                val reason = envelope.optString("message").ifEmpty { "Relay error" }
                                closeInternal(reason)
                                return
                            }
                            "host_left" -> {
                                closeInternal("Host ended the Jam")
                                return
                            }
                        }

                        val targetId = envelope.optString("to")
                        if (targetId.isNotEmpty() && targetId != memberId) return

                        val encrypted = envelope.optString("e").takeIf(String::isNotBlank) ?: return
                        val decrypted = SquareJamCrypto.decrypt(keyB64, encrypted) ?: return
                        val inner = runCatching { JSONObject(decrypted) }.getOrNull() ?: return
                        val senderId = envelope.optString("from", inner.optString("memberId"))
                        onMessage(senderId, inner)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                        closeInternal(reason.ifEmpty { null })
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        closeInternal(t.message ?: "Relay connection failed")
                    }
                },
            )
        }

        fun sendSealed(payload: JSONObject, toMemberId: String? = null) {
            val socket = ws ?: return
            if (closed.get()) return
            val sealed = SquareJamCrypto.encrypt(keyB64, payload.toString())
            val envelope = JSONObject()
                .put("kind", "msg")
                .put("from", memberId)
                .put("e", sealed)
            if (!toMemberId.isNullOrBlank()) {
                envelope.put("to", toMemberId)
            }
            socket.send(envelope.toString())
        }

        fun close(notifyEnd: Boolean = false) {
            if (!closed.compareAndSet(false, true)) return
            if (notifyEnd && isHost) {
                runCatching { ws?.send(JSONObject().put("kind", "end_room").toString()) }
            }
            runCatching { ws?.close(1000, "closed") }
            ws = null
            http.dispatcher.executorService.shutdown()
        }

        private fun closeInternal(reason: String?) {
            if (!closed.compareAndSet(false, true)) return
            ws = null
            http.dispatcher.executorService.shutdown()
            onClosed(reason)
        }
    }

    class Server(
        private val preferredPort: Int = SquareJamModels.DEFAULT_PORT,
        private val onJoin: (memberId: String, name: String, code: String) -> Pair<Boolean, String?>,
        private val onMessage: (memberId: String, msg: JSONObject) -> Unit,
        private val onDisconnect: (memberId: String) -> Unit,
    ) {
        private val running = AtomicBoolean(false)
        private val executor = Executors.newCachedThreadPool()
        private val clients = ConcurrentHashMap<String, ClientHandle>()
        private var serverSocket: ServerSocket? = null

        val port: Int get() = serverSocket?.localPort ?: preferredPort

        private class ClientHandle(
            val socket: Socket,
            val out: DataOutputStream,
        )

        fun start(): Int {
            check(running.compareAndSet(false, true)) { "Server already running" }
            val socket = runCatching { ServerSocket(preferredPort) }
                .getOrElse { ServerSocket(0) }
            serverSocket = socket
            executor.execute { acceptLoop(socket) }
            return socket.localPort
        }

        private fun acceptLoop(socket: ServerSocket) {
            while (running.get() && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Throwable) {
                    break
                }
                executor.execute { handleClient(client) }
            }
        }

        private fun handleClient(socket: Socket) {
            var memberId: String? = null
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = 15_000
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

                val hello = readFrame(input) ?: return
                if (hello.optString("type") != "join") return
                val reqId = hello.optString("memberId").takeIf(String::isNotBlank) ?: return
                val name = hello.optString("name", "Listener")
                val code = hello.optString("code", "")

                val (accepted, errorMessage) = onJoin(reqId, name, code)
                if (!accepted) {
                    runCatching {
                        writeFrame(
                            output,
                            JSONObject()
                                .put("type", "error")
                                .put("message", errorMessage ?: "Unable to join Jam"),
                        )
                    }
                    return
                }

                socket.soTimeout = 0
                memberId = reqId
                clients.put(reqId, ClientHandle(socket, output))?.let { old ->
                    runCatching { old.socket.close() }
                }

                while (running.get() && !socket.isClosed) {
                    val msg = readFrame(input) ?: break
                    if (msg.optString("type") == "leave") break
                    onMessage(reqId, msg)
                }
            } catch (e: Throwable) {
                if (running.get()) {
                    Log.d(TAG, "Client closed: ${e.message}")
                }
            } finally {
                memberId?.let { id ->
                    clients.remove(id)
                    onDisconnect(id)
                }
                runCatching { socket.close() }
            }
        }

        fun broadcast(payload: JSONObject) {
            clients.values.forEach { handle ->
                executor.execute {
                    runCatching { writeFrame(handle.out, payload) }
                        .onFailure { runCatching { handle.socket.close() } }
                }
            }
        }

        fun disconnectClient(memberId: String, reason: String) {
            val handle = clients.remove(memberId) ?: return
            executor.execute {
                runCatching {
                    writeFrame(
                        handle.out,
                        JSONObject().put("type", "kicked").put("message", reason),
                    )
                }
                runCatching { handle.socket.close() }
            }
        }

        fun stop() {
            if (!running.compareAndSet(true, false)) return
            val endMsg = JSONObject().put("type", "ended")
            clients.values.forEach { handle ->
                runCatching { writeFrame(handle.out, endMsg) }
                runCatching { handle.socket.close() }
            }
            clients.clear()
            runCatching { serverSocket?.close() }
            serverSocket = null
            executor.shutdownNow()
        }
    }

    class Client(
        private val onOpen: () -> Unit = {},
        private val onMessage: (JSONObject) -> Unit,
        private val onClosed: (reason: String?) -> Unit,
    ) {
        private val running = AtomicBoolean(false)
        private val executor = Executors.newSingleThreadExecutor()
        private val writeExecutor = Executors.newSingleThreadExecutor()
        private var socket: Socket? = null
        private var out: DataOutputStream? = null

        fun connect(invite: Invite.Lan, memberId: String, name: String) {
            check(running.compareAndSet(false, true)) { "Client already running" }
            executor.execute {
                var closeReason: String? = null
                try {
                    val s = Socket()
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(invite.host, invite.port), 8_000)
                    socket = s
                    val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                    val output = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                    out = output

                    writeFrame(
                        output,
                        JSONObject()
                            .put("type", "join")
                            .put("memberId", memberId)
                            .put("name", name)
                            .put("code", invite.code),
                    )
                    onOpen()

                    while (running.get() && !s.isClosed) {
                        val msg = readFrame(input) ?: break
                        when (msg.optString("type")) {
                            "error", "kicked" -> {
                                closeReason = msg.optString("message").ifEmpty { "Removed from Jam" }
                                break
                            }
                            "ended" -> {
                                closeReason = "Host ended the Jam"
                                break
                            }
                            else -> onMessage(msg)
                        }
                    }
                } catch (e: Throwable) {
                    if (running.get()) {
                        closeReason = e.message ?: "Connection lost"
                    }
                } finally {
                    val wasRunning = running.getAndSet(false)
                    runCatching { socket?.close() }
                    socket = null
                    out = null
                    if (wasRunning) onClosed(closeReason)
                    writeExecutor.shutdownNow()
                    executor.shutdownNow()
                }
            }
        }

        fun send(payload: JSONObject) {
            val output = out ?: return
            if (!running.get()) return
            writeExecutor.execute {
                runCatching { writeFrame(output, payload) }
                    .onFailure { close() }
            }
        }

        fun close() {
            if (!running.compareAndSet(true, false)) return
            val output = out
            if (output != null) {
                runCatching { writeFrame(output, JSONObject().put("type", "leave")) }
            }
            runCatching { socket?.close() }
            socket = null
            out = null
            writeExecutor.shutdownNow()
            executor.shutdownNow()
        }
    }
}
