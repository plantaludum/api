# Configuration of the production stack

Every value that differs from one deployment to another lives in a file of `/etc/plantaludum` on
the machine, never in the repository. The repository holds one example per file, without any real
value, in [`deploy/env`](../../deploy/env).

[`deploy/stack.sh`](../../deploy/stack.sh) gives these files to Docker Compose. It stops before
starting anything when a file is missing, and Compose stops with the name of a required value
that is empty.

## The files

| File | Content | Secret |
| --- | --- | --- |
| `stack.env` | Names, image tags, data folder | No |
| `postgres.env` | Passwords of PostgreSQL | Yes |
| `api.env` | Secrets of the API | Yes |
| `keycloak.env` | First administrator of Keycloak | Yes |
| `grafana.env` | Administrator of Grafana, address of the alerts | Yes |
| `mail.env` | Optional mail relay | Yes, when filled |
| `backup.env` | Backup repository and its password | Yes |
| `dkim/` | DKIM key of the mail service, created at its first start | Yes |
| `backup-ssh/` | SSH key and `known_hosts` of an SFTP backup repository | Yes |

Create them from the examples, readable by `root` only:

```sh
sudo install -d -m 700 /etc/plantaludum /etc/plantaludum/dkim /etc/plantaludum/backup-ssh
for example in deploy/env/*.env.example; do
  sudo install -m 600 "$example" "/etc/plantaludum/$(basename "${example%.example}")"
done
```

Generate each password with `openssl rand -hex 32`.

`PLANTALUDUM_ENV_DIR` makes `deploy/stack.sh` read another folder than `/etc/plantaludum`.

## `stack.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `API_HOSTNAME` | Yes | `proxy` | Public name of the API |
| `AUTH_HOSTNAME` | Yes | `proxy`, `keycloak`, `api` | Public name of Keycloak. It is also the issuer of the tokens the API accepts |
| `GRAFANA_HOSTNAME` | Yes | `proxy`, `grafana` | Public name of Grafana |
| `ACME_EMAIL` | Yes | `proxy` | Address the certificate authority writes to |
| `API_IMAGE` | Yes | `api`, `migrate`, `tools` | Image of the API, `ghcr.io/plantaludum/api:<commit>` |
| `KEYCLOAK_IMAGE` | Yes | `keycloak` | Image of Keycloak, `ghcr.io/plantaludum/keycloak:<commit>` |
| `DATA_DIR` | Yes | `tools` | Folder of the machine with the files to import, seen at `/data` |
| `MAIL_HOSTNAME` | Yes | `mail` | Name the mail service announces ([Outgoing mail](mail.md)) |
| `MAIL_DOMAIN` | No, `plantaludum.org` | `mail`, `grafana` | Domain of the sender `no-reply@<domain>` |
| `DKIM_SELECTOR` | No, `plantaludum` | `mail` | Selector of the DKIM key |

Rarely needed, absent from the example:

| Variable | Default | Read by | Meaning |
| --- | --- | --- | --- |
| `KEYCLOAK_CONSOLE_PORT` | `8090` | `keycloak` | Loopback port of the Keycloak console |
| `HTTP_PORT`, `HTTPS_PORT` | `80`, `443` | `proxy` | Published ports |
| `MAIL_SUBNET` | `10.231.25.0/24` | `mail` | Address range of the mail network. Change it only if the machine already uses this range |
| `GRAFANA_ADMIN_USER` | `admin` | `grafana` | Name of the first Grafana account |
| `CADDY_GLOBAL_OPTIONS` | empty | `proxy` | Extra global option of Caddy. The local variant sets `local_certs` |

## `postgres.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `POSTGRES_PASSWORD` | Yes | `postgres`, `backup` | Superuser `postgres`: the backup and the operator |
| `API_DB_PASSWORD` | Yes | `postgres`, `api`, `migrate`, `tools` | Role `plantaludum` |
| `KEYCLOAK_DB_PASSWORD` | Yes | `postgres`, `keycloak` | Role `keycloak` |
| `MONITORING_DB_PASSWORD` | Yes | `postgres`, `postgres-exporter` | Role `monitoring` |

PostgreSQL reads these passwords once, when it starts on an empty volume. To change one later,
change it in PostgreSQL first, then in the file, then start the stack again:

```sh
deploy/stack.sh exec postgres psql -U postgres -c "ALTER ROLE plantaludum PASSWORD '<new>'"
```

## `api.env`

Every value may stay empty. The file is read by `api` and `tools`.

| Variable | Empty means |
| --- | --- |
| `KEYCLOAK_SYNC_CLIENT_SECRET` | The catch-up of user names from Keycloak is off, and the API logs a warning at its start ([Keycloak profile synchronization](../keycloak-profile-sync.md)) |
| `GBIF_USERNAME`, `GBIF_PASSWORD` | `ingest gbif request` cannot ask GBIF for a download. Importing an archive needs no account |
| `LINEAR_FEEDBACK_*` (nine values) | Feedbacks are stored and not forwarded to Linear |

The file accepts any other variable of the API, such as those of
[enrichment](../enrichment.md). The Compose file sets the rest itself: the `prod` profile, the
database, the addresses of Keycloak, and the export of logs and metrics.

## `keycloak.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `KEYCLOAK_ADMIN_USERNAME` | Yes | `keycloak` | First administrator. Keycloak creates it only while no administrator exists |
| `KEYCLOAK_ADMIN_PASSWORD` | Yes | `keycloak` | Its password |

The settings of the realm are not in a file: they live in the database of Keycloak
([Keycloak realm](../keycloak-realm.md#production)).

## `grafana.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `GRAFANA_ADMIN_PASSWORD` | Yes | `grafana` | Password of the first account. Grafana reads it once, when it creates its database. Change it in Grafana afterwards |
| `ALERT_EMAIL` | Yes | `grafana` | Mailbox that receives every alert |

## `mail.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `RELAYHOST` | No | `mail` | Empty: the service delivers by itself. Filled, such as `[smtp.example.net]:587`: it sends through that server |
| `RELAYHOST_USERNAME`, `RELAYHOST_PASSWORD` | No | `mail` | Account on the relay |

## `backup.env`

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `RESTIC_REPOSITORY` | Yes | `backup` | Address of the repository, outside the machine |
| `RESTIC_PASSWORD` | Yes | `backup` | Password that encrypts the repository |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | For an S3 repository | `backup` | Its access key |

See [Backups](backups.md).

## Keep a copy

A backup holds the databases only. Keep outside the machine, in a password manager:

- `RESTIC_REPOSITORY`, `RESTIC_PASSWORD` and the SSH key of `backup-ssh/`. **Without the
  password, no backup can be read.**
- The other files of `/etc/plantaludum`. They can be written again, but the passwords of
  `postgres.env` must then be changed in the restored databases.
- The DKIM key of `dkim/`. A new key works as soon as its DNS record is published.

## Apply a change

Edit the file, then run:

```sh
deploy/stack.sh up -d
```

Compose recreates only the services whose configuration changed. To deploy another version,
change `API_IMAGE` or `KEYCLOAK_IMAGE` in `stack.env` and run the same command. To go back, set
the previous tag. A schema migration is rolled back as its entry in
[Schema migrations](../liquibase-notes.md) describes.
