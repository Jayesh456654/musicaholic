import { WebSocketServer } from "ws";

const port = Number(process.env.PORT || 8080);
const rooms = new Map(); // code -> Map<ws, { id, role }>

const wss = new WebSocketServer({ port });

wss.on("connection", (ws, req) => {
  const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
  const match = url.pathname.match(/^\/room\/([A-Za-z0-9_-]{4,24})$/);
  if (!match) {
    ws.close(1008, "Invalid room path");
    return;
  }

  const code = match[1].toUpperCase();
  const role = url.searchParams.get("role") === "host" ? "host" : "guest";
  const id = url.searchParams.get("id") || Math.random().toString(36).slice(2);

  let peers = rooms.get(code);
  if (!peers) {
    peers = new Map();
    rooms.set(code, peers);
  }
  if (role === "guest" && peers.size >= 10) {
    ws.send(JSON.stringify({ kind: "relay_error", message: "Jam room full (10/10)" }));
    ws.close(1008, "Full");
    return;
  }

  peers.set(ws, { id, role });

  ws.on("message", (buf) => {
    const raw = buf.toString("utf8");
    let data;
    try {
      data = JSON.parse(raw);
    } catch {
      return;
    }
    if (data.kind === "end_room" && role === "host") {
      const ended = JSON.stringify({ kind: "host_left" });
      for (const [sock] of peers) {
        if (sock !== ws && sock.readyState === 1) {
          sock.send(ended);
          sock.close(1000, "ended");
        }
      }
      return;
    }
    for (const [sock] of peers) {
      if (sock !== ws && sock.readyState === 1) {
        sock.send(raw);
      }
    }
  });

  ws.on("close", () => {
    peers.delete(ws);
    if (peers.size === 0) {
      rooms.delete(code);
      return;
    }
    const notice = JSON.stringify(
      role === "host" ? { kind: "host_left" } : { kind: "peer_left", id },
    );
    for (const [sock] of peers) {
      if (sock.readyState === 1) sock.send(notice);
    }
  });
});

console.log(`musicaholic Jam Relay listening on :${port}`);
