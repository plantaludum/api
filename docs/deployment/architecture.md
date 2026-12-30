# Architecture of the production stack

The whole service runs on one machine, as one Docker Compose project:
[`deploy/compose.yaml`](../../deploy/compose.yaml), started through
[`deploy/stack.sh`](../../deploy/stack.sh). This page lists what runs, what talks to what, and
what the Internet can reach. To install it, follow [First deployment](first-deployment.md).

## Overview

```mermaid
flowchart TB
    internet((Internet))
    operator((Operator, SSH tunnel))

    subgraph machine[The machine]
        proxy["proxy (Caddy)<br/>ports 80 and 443"]

        subgraph app[Application]
            web[web]
            api[api]
            keycloak["keycloak<br/>console on 127.0.0.1:8090"]
            postgres[(postgres)]
        end

        subgraph obs[Observability]
            grafana[grafana]
            collector[otel-collector]
            prometheus[(prometheus)]
            loki[(loki)]
            exporters["node-exporter, cadvisor,<br/>postgres-exporter"]
        end

        mail[mail]
        backup["backup (daily, then exits)"]
    end

    storage[(Backup storage,<br/>outside the machine)]
    recipients((Mail servers))

    internet -->|HTTPS| proxy
    operator -.->|127.0.0.1:8090| keycloak
    proxy --> web
    proxy --> api
    proxy --> keycloak
    proxy --> grafana
    web -->|data| api
    web -->|"sign-in, through the proxy"| proxy
    api --> postgres
    api -->|keys, user names| keycloak
    keycloak --> postgres
    api -->|logs, metrics| collector
    collector --> prometheus
    collector --> loki
    prometheus -->|scrapes| exporters
    prometheus -->|scrapes| keycloak
    grafana --> prometheus
    grafana --> loki
    keycloak -->|e-mail| mail
    grafana -->|alerts| mail
    mail --> recipients
    backup --> postgres
    backup --> storage
```

## Services

| Service | Image | Role | Memory limit |
| --- | --- | --- | --- |
| `proxy` | `caddy` | Ends TLS for the five public names, obtains and renews their certificates, forwards to the web app, the API, Keycloak and Grafana | 128 MB |
| `web` | the web app image | The web app: a Node server that renders the pages, calls the API and keeps the sessions | 256 MB |
| `api` | the API image | The server | 1280 MB |
| `migrate` | the API image | Applies the pending [schema migrations](../liquibase-notes.md) at each start, then exits. The API starts only when it succeeded | 512 MB |
| `tools` | the API image | The maintenance commands `seed`, `ingest`, `enrich`. Runs on request only | 1536 MB |
| `keycloak` | the Keycloak image | Authentication server, with the Plantaludum pages | 1024 MB |
| `postgres` | `postgres:17` | One server, two databases: `plantaludum` and `keycloak` | 1536 MB |
| `otel-collector` | `otel/opentelemetry-collector` | Receives the logs and metrics of the API, forwards them | 384 MB |
| `prometheus` | `prom/prometheus` | Stores the metrics | 640 MB |
| `loki` | `grafana/loki` | Stores the logs | 512 MB |
| `grafana` | `grafana/grafana` | Dashboards and alerts | 768 MB |
| `node-exporter` | `prom/node-exporter` | Metrics of the machine, and the time of the last backup | 96 MB |
| `cadvisor` | `ghcr.io/google/cadvisor` | Metrics of each container | 256 MB |
| `postgres-exporter` | `prometheuscommunity/postgres-exporter` | Metrics of PostgreSQL | 96 MB |
| `mail` | `boky/postfix` | Sends the e-mail of Keycloak and Grafana, DKIM-signed. Receives nothing | 128 MB |
| `backup` | built from `deploy/backup` | Dumps both databases to the backup storage, then exits. Started by a systemd timer | 512 MB |

Every image is pinned to a version in the Compose file. The API and Keycloak images are named in
`stack.env` by the commit they were built from
([Continuous integration](continuous-integration.md#publish-the-images)). A
[deployment](deploy-and-rollback.md) writes those two names and starts the stack again.

The image of the web app is built and published by the `web` repository. `stack.env` names it by
the commit of that repository, in `WEB_IMAGE`. Only a
[deployment of the web app](deploy-and-rollback.md#deploy-the-web-app) writes that name: a
deployment or a rollback of the API keeps it.

The services that run all the time have limits of 7.1 GB together. The machine needs 8 GB of
memory.

Every service that runs all the time restarts by itself after a failure and after a reboot of the
machine (`restart: unless-stopped`). Docker keeps at most 50 MB of console output per service.

### The two images of this repository

- **API image** ([`Dockerfile`](../../Dockerfile)): the server jar, the
  [avatar generator](../avatar-generator.md) compiled for the image, and an entrypoint. Without an
  argument it starts the server. With `migrate`, `seed`, `ingest` or `enrich` it runs that command,
  with the arguments of the wrapper of the same name in the repository. It runs as an unprivileged
  user. `/actuator/info` answers with the version and the commit of the build.
- **Keycloak image** ([`deploy/keycloak/Dockerfile`](../../deploy/keycloak/Dockerfile)): Keycloak
  with the login theme built from the `keycloak-theme` repository at the commit written in that
  file, and its configuration built ahead of time. At its first start it imports
  `dev/keycloak/plantaludum-realm.json` ([Keycloak realm](../keycloak-realm.md)).

### The web app

The `web` service runs the image `ghcr.io/plantaludum/web`, which the `web` repository documents
(`docs/delivery/image.md` there). What the stack gives it:

- Its public address, `https://<WEB_HOSTNAME>`.
- The address of the API inside the stack, `http://api:8080`. The browser of a visitor never
  calls the API: the server of the web app does, and it does not go through the proxy, DNS or a
  certificate.
- The address of the realm, `https://<AUTH_HOSTNAME>/realms/plantaludum`, the public one. See
  [Networks](#networks) for why, and for how the call stays on the machine.
- Its two secrets, from `web.env` ([Configuration](configuration.md#webenv)).
- The volume `web_sessions`, for the file of its sessions.

It runs as one container. It keeps the sessions in one SQLite file and renews a token under a
lock held in memory, so a second container would break both.

It depends on no other service to start: without the API or without Keycloak it serves guests.
At its start it downloads the heading typeface from its publisher, once, into its volume. When
the download fails, it starts anyway, writes a line to its output, and shows the headings in the
text typeface until a later start succeeds.

## Names

Five DNS names point to the machine. The values are in `stack.env`.

| Name (example) | Variable | Serves | What the proxy forwards |
| --- | --- | --- | --- |
| `api.plantaludum.org` | `API_HOSTNAME` | The API | `/api/*` and `/actuator/info`. Anything else answers 404: the other actuator routes and the OpenAPI document stay inside the stack |
| `auth.plantaludum.org` | `AUTH_HOSTNAME` | Keycloak | `/realms/*` and `/resources/*`. Anything else answers 404: the console and the administration interface (`/admin/*`) are never public |
| `grafana.plantaludum.org` | `GRAFANA_HOSTNAME` | Grafana | Everything. Grafana asks for an account on every page and every query |
| `plantaludum.org` | `WEB_HOSTNAME` | The web app | Everything |
| `www.plantaludum.org` | `WEB_REDIRECT_HOSTNAME` | Nothing | Nothing. Every request gets a permanent redirect to the same path and query on `https://<WEB_HOSTNAME>` |

The web app is served on one name only. Its session cookie and the return addresses of its
sign-in belong to that origin, so the `www` name redirects and never reaches the web app. The
proxy obtains a certificate for the `www` name too: `https://www.plantaludum.org` redirects
without a certificate warning.

`plantaludum.org` is also the domain of the mail the stack sends. Its mail records stay as they
are ([Outgoing mail](mail.md)); the address record of the domain itself is added next to them.

A sixth name, `mail.plantaludum.org` (`MAIL_HOSTNAME`), is the name the mail service announces.
No service listens on it ([Outgoing mail](mail.md)).

## What is published

**Only the proxy publishes ports to the Internet: 80 and 443.** Port 80 redirects to HTTPS and
answers the certificate authority.

Docker publishes a port past the firewall of the host. For that reason a service that must stay
private declares no port at all, instead of relying on a firewall rule.

One more port is published, on the loopback interface only: `127.0.0.1:8090`, the Keycloak
console. It is reachable from the machine itself, so an operator opens it through an SSH tunnel:

```sh
ssh -L 8090:localhost:8090 <user>@<machine>
```

then <http://localhost:8090/admin/>. The port in the browser must be 8090 too: Keycloak is told
that its console lives at that address.

The web app, PostgreSQL, Prometheus, Loki, the collector, the exporters and the mail service
publish nothing.

## Networks

A service reaches another one only when they share a network.

| Network | Services | Purpose |
| --- | --- | --- |
| `edge` | `proxy`, `web`, `api`, `keycloak`, `grafana` | What the proxy forwards to. The web app also reaches the API and the proxy here |
| `data` | `postgres`, `api`, `migrate`, `tools`, `keycloak`, `postgres-exporter`, `backup` | PostgreSQL and its clients. The API also reads the keys of Keycloak here |
| `observability` | `otel-collector`, `prometheus`, `loki`, `grafana`, the three exporters, `api`, `keycloak` | Telemetry. This network has no route to the Internet |
| `mail` | `mail`, `keycloak`, `grafana` | The mail service accepts a message from this network only. Its address range is fixed (`10.231.25.0/24`) |

The proxy and the web app therefore cannot reach PostgreSQL, and the mail service cannot be
reached by the API, by the web app or from outside.

The API reads the signing keys and the administration interface of Keycloak on the internal
address `http://keycloak:8080`. It accepts a token only when its issuer is the public address
`https://<AUTH_HOSTNAME>/realms/plantaludum`. So the API starts without depending on DNS, on the
certificate or on the proxy.

The web app cannot do the same. It reads the description of the realm at the address of the
realm, and refuses a description that announces another address. Keycloak announces its public
address whatever address it is called on. So the web app calls the public name, and the proxy
has that name as an alias on the `edge` network: from the container of the web app,
`<AUTH_HOSTNAME>` resolves to the proxy, which answers with its real certificate. A sign-in
therefore does not depend on public DNS, and the call does not leave the machine.

The API counts its rate limits by client address. For a request that comes through the proxy,
the proxy gives the address of the client. For a request the web app makes for a visitor, the
web app gives the address of that visitor, which it received from the proxy. The API accepts
such an address from a private address only, which every container of the stack has. On the
public name of the API, the proxy replaces whatever address a client claims by the real one.

Inside PostgreSQL, each database has its own role, and a role connects to its own database only.
The exporter uses a third role that reads statistics and no table
([`deploy/postgres/init`](../../deploy/postgres/init/01-roles-and-databases.sh)).

## Volumes

| Volume | Content | Lost if removed |
| --- | --- | --- |
| `postgres_data` | Both databases | Everything. Restored from a [backup](backups.md) |
| `proxy_data`, `proxy_config` | Certificates and their keys | Nothing lasting: the proxy asks for new certificates. Removing them often meets the rate limit of the authority |
| `prometheus_data` | Metrics, 30 days or 8 GB | The history of the metrics |
| `loki_data` | Logs, 14 days | The history of the logs |
| `grafana_data` | Accounts of Grafana and state of the alerts | The accounts. Dashboards, data sources and alert rules come from files |
| `web_sessions` | The sessions of the web app, with their tokens encrypted, and its copy of the heading typeface | Every user of the web app is signed out and signs in again. Nothing else: the web app downloads the typeface again. Not backed up ([Backups](backups.md#what-is-backed-up)) |
| `mail_queue` | Messages that wait for a receiving server | Those messages |
| `backup_metrics` | Time of the last successful backup | The "stale backup" alert fires until the next backup |
| `backup_work` | Dumps during a backup or a restore. Empty otherwise | Nothing |

Two folders of the machine are mounted too: `/etc/plantaludum/dkim` (the DKIM key of the mail
service) and the data folder `DATA_DIR`, read-only, where an operator puts the files to import.

Only the databases are backed up: the sessions of the web app are not. The DKIM key and the files of `/etc/plantaludum` are kept by
the operator ([Configuration](configuration.md#keep-a-copy)).

## What a start does

`deploy/stack.sh up -d` starts PostgreSQL, waits for it, runs `migrate`, then starts the API. The
web app starts at once, with the image `WEB_IMAGE` names. On
an empty machine PostgreSQL first creates the roles and the two empty databases, and Keycloak
imports the realm. A failed migration leaves the API stopped, and `deploy/stack.sh logs migrate`
shows why.

A [deployment](deploy-and-rollback.md) runs `migrate` as a step of its own before this start,
so that a failing migration is reported while the previous API still runs. The `migrate` of the
start then finds nothing to apply.

The local variant in [`deploy/local`](../../deploy/local/README.md) runs the same file on a
developer machine.
