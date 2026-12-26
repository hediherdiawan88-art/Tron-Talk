# Tron Talk Internet Relay (experimental)

An optional, **private, in-memory** WebSocket relay. Offline mode does not need this server.
No default public service, user account, storage, recording, or analytics is provided.
The source is intended for controlled development/testing and does not imply that a
public relay has been deployed.

## Local test
Requires Node.js 22+ and the pinned npm lockfile.

```sh
npm ci --omit=optional --ignore-scripts
npm test
```

Generate a fresh invite secret (store privately, do not commit it or place it in screenshots):

```sh
node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"
```

The operator configures `TRON_RELAY_ROOMS` in the server's environment as
a JSON array with `id`, `name`, and `token` (the generated secret); optionally
`codec` can be `"adpcm"` (default) or `"opus"`. The invite must be at least 43 base64url
characters. Use one strong random token per room, rotate on compromise,
and use separate private rooms for separate groups. No six-digit LAN PIN reuse.

```sh
# This is a placeholder: replace REPLACE_WITH_RANDOM_BASE64URL with the generated token.
export TRON_RELAY_ROOMS='[{"id":"regu-demo","name":"Regu Demo","token":"REPLACE_WITH_RANDOM_BASE64URL","codec":"adpcm"}]'
npm start
```

Default bind is 127.0.0.1:8080 with a `GET /health` readiness endpoint and
`/radio` WebSocket path. Plaintext is restricted to loopback (for a TLS reverse proxy).
A real Android client accepts **only wss://example.invalid/radio** style URLs with
a valid trusted certificate and no userinfo/query/fragment or redirects. For direct
TLS, set both `TRON_RELAY_TLS_KEY` and `TRON_RELAY_TLS_CERT` to the local certificate
files, then select the bind address and port. For a reverse proxy, forward only the
intended path and force HTTPS/WSS with authenticated upgrade headers preserved; do not
expose the loopback relay's plaintext port publicly. Do not add a real public service
or change the school's domain without authorization.

Client supplies the WSS URL, matching room ID and secret privately. Do not persist
the token in ordinary logs, QR screenshots or analytics. Operator room token is
also the AES-GCM key derivation input (room-bound context), so the relay operator
can derive the audio key; this is **not end-to-end encryption against the operator**.
WSS supplies transport encryption, and the room-key AES-GCM adds authenticated
audio payload encryption. Control/roster/chat are protected by WSS, not independently
end-to-end encrypted. Room membership is invite-based, not identity-based; any invite
holder can authenticate and should be trusted.

## Protocol v1
Handshake: upgrade with `Authorization: Bearer <token>` and `X-Tron-Room`; send JSON
`JOIN` with peerId/callSign/channel/codec. JOIN_OK reports the configured codec. Codec
is pinned to each private room, and mismatched joins are rejected. ADPCM is stable
fallback; enable Opus only after the client audio engine actually supports the same
wire format on every participant. No mid-session codec switch.

Control frames: PTT_REQUEST/PTT_GRANT/PTT_BUSY, PTT_RELEASE, FLOOR_STATE, UPDATE_PROFILE,
ROSTER, CALL_ALERT, CHAT_MSG, PING/PONG. Server owns the floor per channel and routes
only authenticated speaker audio to matching channel members. Binary audio uses the
existing 12-byte TT header (magic, version, channel, sequence, Java peer hash), with
AES-GCM nonce/ciphertext/tag afterwards; the complete header is AAD. Sequence, sender
and floor checks, idle/maximum talk timers, per-client limits, bounded rooms/sockets,
payload caps, and channel isolation are enforced. Chat is relayed live (not retained).
An interrupted talk spurt is not replayed on reconnect. No automatic reconnect to
other rooms or unconfigured hosts.

## Verification limits
Node loopback tests exercise authorization, floor arbitration, audio routing/isolation
and replay/spoof rejection, release/timeout/disconnect, public plaintext bind denial,
and strict room codec matching. Public WSS deployment, Android physical-device audio,
locked-screen behavior and network fallback must be tested separately. Not for
certified emergency communication. Secure production deployment also needs operator
rate limits, invite rotation/revocation and monitoring with no content logging.
