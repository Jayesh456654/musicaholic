# musicaholic Jam Relay

A tiny, zero-knowledge WebSocket relay so up to **10 people** can join a musicaholic Group Jam from **anywhere** (4G/5G/different networks). All room state, song titles, and member names are end-to-end encrypted (`AES-128-GCM`) on the phones before reaching the relay.

## Option A: Deploy to Cloudflare Workers (Free Tier, ~1 min)

```bash
cd jam-relay
npx wrangler login
npx wrangler deploy
```

Copy the deployed `https://musicaholic-jam-relay.<your-subdomain>.workers.dev` URL (or `wss://...`) into the **Relay URL** field in musicaholic's **Jam → Anywhere** tab if you self-host your own worker. Guests don't need to enter anything—scanning the QR code or tapping the `musicaholic://jam?...` link connects them automatically.

## Option B: Run on Node.js / VPS / Render / Railway

```bash
cd jam-relay
npm install
PORT=8080 node server.mjs
```
