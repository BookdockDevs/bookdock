# Deploy and recover Bookdock

The [Compose file](../docker-compose.yml) runs Web and the API in one container. Run the following commands from its directory. For a first installation, start with the published image:

```sh
docker compose pull
docker compose up -d
docker compose logs --tail=100 bookdock
```

Open `http://localhost:18423` and create the owner account **before** exposing the instance. `GET /api/v1/health` checks the running server, not the availability of remote books. The browser extension and iOS app are separate clients.

## Ports and reverse proxies

The default mapping is `18423:18423`. To serve on another host port, change only the left side, for example `8080:18423`. To restrict a host-based proxy's upstream to loopback, use `127.0.0.1:18423:18423`. Changing `PORT` instead changes the container listener and requires updating the right side too.

For remote access, terminate HTTPS at the proxy. Forward the site root and `/api/v1/` to the same instance. Allow the intended upload sizes, byte ranges and long-lived streaming responses. Set `TRUSTED_PROXIES` to the immediate proxy addresses as seen by Bookdock. Have the proxy replace untrusted client address headers. Do not trust every address to fix rate limiting.

## Backup and restore

A server backup covers only server-owned data. Before upgrading or migrating:

1. Note the running application version, image and volume mappings. Stop writes with `docker compose stop bookdock`. Keep other writers off the same database and remote store until the copy is complete.
2. Copy the complete mounted data directory (`./data` → `/data` by default), including hidden files, database sidecars, local assets, managed releases and snapshots. Preserve file permissions. If `DB_PATH` points outside this directory, separately persist and copy its database and sidecars.
3. Keep the Compose configuration and any externally supplied `JWT_SECRET` securely with the recovery material. Otherwise preserve `.jwt-secret` in the data directory. Changing the key can make encrypted service credentials unreadable.
4. If storage is tiered, back up the corresponding WebDAV or S3 objects at the same point in time. Evicted books may exist **only** on the remote. Browsing a remote import source alone does not enable tiering.
5. Verify the copy before restarting with `docker compose start bookdock`. Protect device originals and unsynced reading data on each device; neither the server volume nor a removable download cache backs them up.

To restore, stop the destination, preserve its existing data separately, and restore the matching data directory, database, remote objects, configuration and secrets together. Start with a compatible image and verify login, a local book, a remote-only book if applicable, and personal records. Test restoration against isolated copies, never a production remote store. Do not run older application code against a newer schema.

## Updating

Read the [release notes](../CHANGELOG.md) for migration prerequisites. The owner can update managed application files in the Web interface. The launcher checks the replacement and can restore the pre-update database snapshot on startup failure. That snapshot is **not** a backup of book files, external objects or device data.

To update the container and launcher, run `docker compose pull` followed by `docker compose up -d`. A managed release on the volume can take precedence over an older image; changing the image tag alone is not a downgrade. See [release selection and rollback](architecture/releases.md).

## Environment variables

Add overrides under `services.bookdock.environment` and run `docker compose up -d` to recreate the container. `BOOKDOCK_IMAGE` is a Compose substitution, not an application setting. See [server validation](../apps/server/src/env.ts) and [resolved configuration](../apps/server/src/config.ts).

| Variable | Default | Scope |
|---|---|---|
| `PORT` | `18423` | Container listener, launcher and health check; 1–65535 |
| `DATA_DIR` | `/data` in Docker | Persistent root; repository `data/` in development |
| `DB_PATH` | `DATA_DIR/bookdock.db` | SQLite file; mount its parent if outside the volume |
| `JWT_SECRET` | Generated in `DATA_DIR/.jwt-secret` | Server encryption key material; keep stable across restarts |
| `LOG_LEVEL` | `info` | `debug`, `info`, `warn` or `error` |
| `UPLOAD_MAX_BYTES` | `104857600` | Book upload default (100 MiB); the owner’s instance limit takes precedence |
| `FONT_UPLOAD_MAX_BYTES` | `104857600` | Font upload (100 MiB) |
| `FONT_CACHE_MAX_MB` | `512` | Rebuildable built-in font shard cache |
| `AVATAR_UPLOAD_MAX_BYTES` | `5242880` | Avatar input (5 MiB); GIF thumbnail output is capped separately at 2 MiB |
| `PERSONAL_SOURCE_UPLOAD_MAX_BYTES` | `20971520` | Personal metadata source upload (20 MiB) |
| `AUTH_RPM` | `5` | Failed login and invite-guess limit; 1–120 |
| `TRUSTED_PROXIES` | `127.0.0.1,::1` | Comma-separated addresses or CIDRs; `none` disables forwarded address trust |
| `STORAGE_DRIVER` | `localfs` | Only supported environment value. Configure remote tiering in instance settings. |
| `AI_MAX_OUTPUT_TOKENS` | `8192` | Output ceiling; 1–65536 |
| `AI_RPM` | `20` | Chat requests per user per minute; 1–120, one active request per user |
| `AI_TIMEOUT_MS` | `300000` | Provider operation timeout; 1000–300000 ms |

Configure [AI connections and models](architecture/ai.md) in the app, not through provider environment variables. `BOOKDOCK_LAUNCHER_NONCE` is internal to a single launcher boot; do not set it in Compose.
