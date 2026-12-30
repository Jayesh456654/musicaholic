// Zero-knowledge WebSocket relay for musicaholic Group Jam (Cloudflare Workers Durable Objects).
// Messages stay AES-GCM encrypted between phones; the relay only forwards sealed envelopes per room.

const MAX_MSG_CHARS = 262144;
const RATE_WINDOW_MS = 5000;
const RATE_MAX_MSGS = 30;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const match = url.pathname.match(/^\/room\/([A-Za-z0-9_-]{4,24})$/);
    if (!match) {
      return new Response("musicaholic Jam Relay", { status: 200 });
    }
    const roomCode = match[1].toUpperCase();
    const id = env.JAM_ROOMS.idFromName(roomCode);
    return env.JAM_ROOMS.get(id).fetch(request);
  },
};

export class JamRoomDO {
  constructor(state) {
    this.state = state;
    this.peers = new Map(); // socket -> { id, role, windowStart, msgCount }
  }

  async fetch(request) {
    if (request.headers.get("Upgrade") !== "websocket") {
      return new Response("Expected WebSocket", { status: 426 });
    }
    const url = new URL(request.url);
    const role = url.searchParams.get("role") === "host" ? "host" : "guest";
    const peerId = url.searchParams.get("id") || crypto.randomUUID();

    if (role === "guest" && this.peers.size >= 10) {
      return new Response("Jam room full (10/10)", { status: 429 });
    }

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();

    const meta = { id: peerId, role, windowStart: Date.now(), msgCount: 0 };
    this.peers.set(server, meta);

    server.addEventListener("message", (event) => {
      const raw = typeof event.data === "string" ? event.data : "";
      if (!raw || raw.length > MAX_MSG_CHARS) return;

      const now = Date.now();
      if (now - meta.windowStart > RATE_WINDOW_MS) {
        meta.windowStart = now;
        meta.msgCount = 0;
      }
      if (++meta.msgCount > RATE_MAX_MSGS) return;

      let data;
      try {
        data = JSON.parse(raw);
      } catch {
        return;
      }
      if (data.kind === "end_room" && role === "host") {
        const ended = JSON.stringify({ kind: "host_left" });
        for (const [sock] of this.peers) {
          if (sock !== server) {
            try { sock.send(ended); sock.close(1000, "ended"); } catch {}
          }
        }
        return;
      }
      for (const [sock] of this.peers) {
        if (sock !== server) {
          try { sock.send(raw); } catch {}
        }
      }
    });

    const cleanup = () => {
      const info = this.peers.get(server);
      this.peers.delete(server);
      if (!info) return;
      const notice = JSON.stringify(
        info.role === "host"
          ? { kind: "host_left" }
          : { kind: "peer_left", id: info.id },
      );
      for (const [sock] of this.peers) {
        try { sock.send(notice); } catch {}
      }
    };

    server.addEventListener("close", cleanup);
    server.addEventListener("error", cleanup);

    return new Response(null, { status: 101, webSocket: client });
  }
}
