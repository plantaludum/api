# Observability in production

How to see what the deployed service does, and what wakes the operator up. The signals the API
emits, their names and the queries to read them are described in
[Observability](../observability.md): they are the same in production.

## Access Grafana

Open `https://<GRAFANA_HOSTNAME>`. Every page and every query asks for an account: an anonymous
request is answered with 401.

The first account is `admin`, with the password of `grafana.env`. Grafana reads that password
once. After the first sign-in:

1. change the password of `admin` (*Profile* → *Change password*);
2. create a personal account for each operator (*Administration* → *Users*).

Nobody can create an account by themselves.

Prometheus and Loki have no public address and no authentication of their own. They are reached
through Grafana only (*Explore*), or from the machine:

```sh
deploy/stack.sh exec prometheus wget -qO- 'http://localhost:9090/api/v1/query?query=up'
```

## Dashboards

Both come from files and cannot be changed in Grafana. To change one, change its file.

| Dashboard | Shows | File |
| --- | --- | --- |
| API overview (home page) | Requests, errors, durations, use cases, jobs, GBIF calls, JVM | `dev/observability/grafana/dashboards/api-overview.json`, shared with the local stack |
| Infrastructure | The machine (processor, memory, disk, network), each container (memory, processor, starts, memory against its limit), PostgreSQL (connections, size), and the age of the last backup | `deploy/observability/grafana/dashboards/infrastructure.json` |

Where the infrastructure metrics come from:

| Exporter | Metrics |
| --- | --- |
| `node-exporter` | The machine. It also publishes the time of the last successful backup |
| `cadvisor` | Each container, and the network interfaces of the machine |
| `postgres-exporter` | PostgreSQL, with a role that reads statistics only |

Prometheus also scrapes the metrics of Keycloak. No dashboard shows them: query them in
*Explore* with `{job="keycloak"}`.

Every series and log record of the API carries `deployment_environment_name="prod"`. The version
of the running build is in `target_info`:

```promql
target_info{job="plantaludum-api"}
```

A maintenance command (`deploy/stack.sh run --rm tools …`) exports nothing: its output is on the
console only.

## Retention

| Data | Kept | Set in |
| --- | --- | --- |
| Metrics | 30 days, or 8 GB if reached first | `--storage.tsdb.retention.*` of `prometheus` in `deploy/compose.yaml` |
| Logs | 14 days | `retention_period` in `deploy/observability/loki.yaml` |
| Console output of each container | 50 MB | `x-logging` in `deploy/compose.yaml` |

The logs are kept for a shorter time because they hold user identifiers.

## Alerts

Grafana evaluates six rules every minute and sends an e-mail to `ALERT_EMAIL`, through the
[mail service](mail.md), when one fires and again when it recovers. A firing alert is repeated
every 12 hours. The rules are in
[`deploy/observability/grafana/provisioning/alerting/rules.yaml`](../../deploy/observability/grafana/provisioning/alerting/rules.yaml):
change this page with that file.

| Alert | Fires when | Severity |
| --- | --- | --- |
| API not reporting | The API sent no metric for 2 minutes, during 5 minutes | critical |
| API server errors | More than 5% of the requests are answered with a `5xx` status, during 10 minutes | critical |
| PostgreSQL down | The exporter cannot reach PostgreSQL, during 2 minutes | critical |
| Disk nearly full | A disk of the machine is more than 85% full, during 10 minutes | warning |
| Container restarting | A service started more than 3 times in 30 minutes | warning |
| Backup stale | No backup succeeded for 36 hours, or none ever did, during 15 minutes | critical |

An e-mail arrives about 8 minutes after the API stops, and its recovery about 5 minutes after it
is back.

**"Backup stale" fires on a new stack**, 15 minutes after the first start, until the first backup
succeeded. This is intended: a stack without a backup is in alert.

### What to do

Start with `deploy/stack.sh ps`: it shows each service with its state.

**API not reporting.** The API is stopped, restarts in a loop, or cannot reach the collector.

```sh
deploy/stack.sh ps api migrate otel-collector
deploy/stack.sh logs --tail 100 api
deploy/stack.sh logs migrate
```

- `migrate` exited with an error: the API waits for it. Its log names the failing change set
  ([Schema migrations](../liquibase-notes.md)). Go back to the previous image if needed.
- The API restarts in a loop: its log ends with the cause, often a database that is down or a
  wrong value in `api.env`.
- The API is healthy and `otel-collector` is not: `deploy/stack.sh up -d otel-collector`.

**API server errors.** Open the API overview dashboard: the error panels name the routes and the
use cases. Then read the errors in *Explore*, on Loki:

```logql
{service_name="plantaludum-api", severity_text="ERROR"}
```

If it started with a deployment, set the previous image tag in `stack.env`
([Configuration](configuration.md#apply-a-change)).

**PostgreSQL down.** The API and Keycloak cannot work.

```sh
deploy/stack.sh logs --tail 100 postgres
df -h
```

A full disk is the usual cause: free space, then `deploy/stack.sh up -d`. If the data is damaged,
[restore a backup](backups.md#restore).

**Disk nearly full.** PostgreSQL stops writing when the disk is full.

```sh
df -h
docker system df
sudo du -sh /var/lib/docker/volumes/* | sort -h | tail
```

- Unused images of earlier deployments: `docker image prune -a`.
- Dumps left by an interrupted restore: `deploy/stack.sh run --rm backup rm -rf /work/dumps /work/restore`.
- Otherwise the databases grew: get a larger disk.

**Container restarting.** The e-mail names the service.

```sh
deploy/stack.sh logs --tail 200 <service>
docker inspect --format '{{.State.OOMKilled}} {{.State.ExitCode}}' "$(deploy/stack.sh ps -q <service>)"
```

`true` means the service reached its memory limit: the "Memory against the limit" panel shows it.
Raise `mem_limit` of the service in `deploy/compose.yaml`.

**Backup stale.**

```sh
journalctl -u plantaludum-backup.service -n 50
systemctl list-timers plantaludum-backup.timer
deploy/stack.sh run --rm backup
```

The output of the run names the cause: storage unreachable, wrong password, full storage. See
[Backups](backups.md).

### Limits of the alerts

Grafana, the mail service and the API run on the same machine. A machine that is down, or
without network, sends nothing. An uptime check from outside is not part of the stack: any
external service that requests `https://<API_HOSTNAME>/api/v1/status` and expects 204 fills this
gap.

To check that an alert reaches the mailbox: *Alerting* → *Contact points* → `operator-email` →
*Test*.

## Differences with the local stack

The local stack is the `observability` profile of `dev/docker-compose.yaml`
([Observability](../observability.md)).

| | Local stack | Production stack |
| --- | --- | --- |
| Started | On request, with a Compose profile | Always, with the stack |
| Export from the API | Off by default (`OBSERVABILITY_EXPORT_ENABLED`) | On |
| Environment label | `dev` | `prod` |
| Grafana access | `http://localhost:3000`, no login, administrator rights for everyone | `https://<GRAFANA_HOSTNAME>`, an account for everything |
| Prometheus, Loki, collector | Published on `127.0.0.1` | Not published |
| Retention of the metrics | Default of Prometheus (15 days) | 30 days or 8 GB |
| Retention of the logs | None: kept until the volume is removed | 14 days |
| Infrastructure metrics | None | Machine, containers, PostgreSQL, Keycloak |
| Dashboards | API overview | API overview and Infrastructure |
| Alerts | None | Six rules, by e-mail |
| Collector pipeline | Same files in `dev/observability` and `deploy/observability`: keep them in step | |
