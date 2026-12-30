# First deployment

How to bring the whole service up on a new machine, from nothing, in the order that works. Read
[Architecture](architecture.md) first to know what you are installing.

Plan half a day. The DNS records and the opening of the mail port depend on others and can take
a day to be effective: ask for them first (steps 2 and 8).

To rehearse these steps on your own computer, use the [local variant](../../deploy/local/README.md):
it says what replaces each step.

## What you need

- A Hetzner account, and the right to edit the DNS zone of `plantaludum.org`.
- A mailbox for the alerts and for the certificate authority.
- The two images of the commit to deploy, and an image of the web app (step 5).
- The files to import: a Catalogue of Life archive and a GBIF download
  ([Imports](../ingestion.md)).
- A password manager, for the copies of step 4.

On the machine, every `deploy/stack.sh` command reads `/etc/plantaludum`, which only `root`
reads: run them as `root` or with `sudo`.

## 1. The machine

| | Minimum |
| --- | --- |
| Architecture | x86-64. The published images are `linux/amd64` |
| Memory | 8 GB |
| Processor | 4 virtual cores |
| Disk | 80 GB |
| System | Debian 13 or Ubuntu 24.04 |

The loaded databases take 2 GB, the metrics up to 8 GB, the files to import 3 GB, and a restore
test needs the size of the databases once more.

1. Create the server with your SSH key. Sign in, then update it:

   ```sh
   apt update && apt upgrade -y
   ```

2. Refuse password sign-in over SSH: in `/etc/ssh/sshd_config`, `PasswordAuthentication no`,
   then `systemctl reload ssh`.
3. Create a **Hetzner Cloud firewall** for the server, with three inbound rules: TCP 22, 80
   and 443. Use the firewall of Hetzner and not `ufw`: Docker publishes its ports past the
   firewall of the host. The stack itself publishes only 80 and 443
   ([Architecture](architecture.md#what-is-published)).
4. Install Docker Engine with its Compose plugin, from the
   [Docker documentation](https://docs.docker.com/engine/install/). Check:

   ```sh
   docker compose version
   ```

5. Get the repository, where the backup timer expects it:

   ```sh
   git clone https://github.com/plantaludum/api.git /opt/plantaludum/api
   cd /opt/plantaludum/api
   ```

Every command below runs from `/opt/plantaludum/api`.

## 2. DNS

Create six `A` records that point to the public address of the server:

| Name | For |
| --- | --- |
| `api.plantaludum.org` | The API |
| `auth.plantaludum.org` | Keycloak |
| `grafana.plantaludum.org` | Grafana |
| `plantaludum.org` | The web app. The record of the domain itself, next to its mail records, which stay as they are |
| `www.plantaludum.org` | The name that redirects to the web app |
| `mail.plantaludum.org` | The name the mail service announces |

Wait until they resolve before step 6: the proxy asks for a certificate for the first five at its
start, and the authority limits the failed attempts.

```sh
dig +short api.plantaludum.org auth.plantaludum.org grafana.plantaludum.org \
  plantaludum.org www.plantaludum.org mail.plantaludum.org
```

Create the mail records of step 8 at the same time if you already can.

## 3. The backup storage

Buy and prepare the storage outside the machine: [Backups, the storage](backups.md#the-storage).
At the end you have a repository address, an SSH key in `/etc/plantaludum/backup-ssh` and a restic
password.

## 4. The configuration files

Create the files of `/etc/plantaludum` from the examples and fill them:
[Configuration](configuration.md) describes every value.

```sh
install -d -m 700 /etc/plantaludum /etc/plantaludum/dkim /etc/plantaludum/backup-ssh
for example in deploy/env/*.env.example; do
  install -m 600 "$example" "/etc/plantaludum/$(basename "${example%.example}")"
done
mkdir -p /srv/plantaludum/data
```

| File | Fill now |
| --- | --- |
| `stack.env` | `ACME_EMAIL`. The names if they differ from the example. The image tags come at step 5 |
| `postgres.env` | Four passwords, each from `openssl rand -hex 32` |
| `keycloak.env` | A name and a password for the first administrator |
| `grafana.env` | A password, and `ALERT_EMAIL` |
| `backup.env` | The repository and its password, from step 3 |
| `api.env` | Nothing yet. The sync secret comes at step 7 |
| `web.env` | `SESSION_SECRET`, from `openssl rand -base64 32`. For `KEYCLOAK_CLIENT_SECRET`, write `not-set`: the stack refuses an empty value, and the real one comes at step 7 |
| `mail.env` | Nothing, unless you send through a relay ([Outgoing mail](mail.md#relay-through-another-smtp-service)) |

**Copy to the password manager now**: the restic password, the repository address, the SSH key of
the backup, and the passwords you generated.

## 5. The images

The images of a commit are published when it is pushed to `staging`
([Continuous integration](continuous-integration.md#publish-the-images)). Deploy the commit of
`main`: it is a commit of `staging` that was promoted, so its images exist.

```sh
git ls-remote https://github.com/plantaludum/api.git refs/heads/main
```

Then:

1. set both tags in `/etc/plantaludum/stack.env`:

   ```sh
   API_IMAGE=ghcr.io/plantaludum/api:<commit>
   KEYCLOAK_IMAGE=ghcr.io/plantaludum/keycloak:<commit>
   ```

   and the tag of the web app, which is a commit of the `web` repository. Its image is published
   when the checks of a commit of `main` pass there:

   ```sh
   git ls-remote https://github.com/plantaludum/web.git refs/heads/main
   docker manifest inspect ghcr.io/plantaludum/web:<commit of web> > /dev/null && echo published
   ```

   ```sh
   WEB_IMAGE=ghcr.io/plantaludum/web:<commit of web>
   ```

2. put the repository of the machine on the same commit, so that the Compose file matches the
   images:

   ```sh
   git fetch && git checkout <commit>
   ```

The images are public: the machine needs no account on the registry.

## 6. First start

Check the configuration, then start:

```sh
deploy/stack.sh config --quiet
deploy/stack.sh up -d
deploy/stack.sh ps --all
```

`config` names a required value that is still empty. The first `up` downloads the images, then:

1. PostgreSQL creates its roles and two empty databases;
2. `migrate` creates the schema of the API and exits with 0;
3. Keycloak creates its schema and imports the realm `plantaludum`;
4. the proxy obtains the five certificates;
5. the web app downloads its heading typeface and starts. It serves guests: nobody can sign in
   until step 7.

After two or three minutes, every service is `Up`, `migrate` is `Exited (0)`, and the services
with a health check, Keycloak included, show `(healthy)`. Wait for that state of Keycloak before
step 7: until then it refuses the commands of an administrator. Then:

```sh
curl -i https://api.plantaludum.org/api/v1/status      # 204
curl -s https://api.plantaludum.org/actuator/info      # the commit of step 5
curl -s https://plantaludum.org/version                # the commit of web of step 5
```

If a service does not start: `deploy/stack.sh logs <service>`. A certificate that does not come
is a DNS record that does not point to the machine yet, or a closed port 80:
`deploy/stack.sh logs proxy`.

The "Backup stale" alert fires 15 minutes after this start, until step 10. If the mail works, it
is your first e-mail.

## 7. Realm settings

The import created the realm from `dev/keycloak/plantaludum-realm.json`. Five settings depend on
the deployment and are not in that file. [Keycloak realm](../keycloak-realm.md#production)
explains each one.

Open the console through an SSH tunnel, from your computer:

```sh
ssh -L 8090:localhost:8090 root@<machine>
```

then <http://localhost:8090/admin/>, and sign in with the administrator of `keycloak.env`.

1. **Your own administrator account.** The first administrator is temporary. In the realm
   `master`: *Users* → *Add user*, set a password in *Credentials* (not temporary), and in
   *Role mapping* assign the role `admin`. Sign in with it, then delete the first administrator.
   Keep the new account in the password manager.
2. **E-mail.** In the realm `plantaludum`: *Realm settings* → *Email*, with the values of
   [Outgoing mail](mail.md#settings-of-the-two-senders): from `no-reply@plantaludum.org`, host
   `mail`, port `587`, no encryption, no authentication.
3. **The sync secret.** *Clients* → `plantaludum-sync` → *Credentials* → copy *Client Secret*.
   On the machine, set it in `/etc/plantaludum/api.env`:

   ```sh
   KEYCLOAK_SYNC_CLIENT_SECRET=<the secret>
   ```

   then apply and check:

   ```sh
   deploy/stack.sh up -d
   deploy/stack.sh logs api | grep -i 'profile sync'
   ```

   The log says `Keycloak catch-up active`, where it warned `catch-up inactive` before.
4. **The client of the web app.** *Clients* → `plantaludum-web` → *Settings*: replace the three
   *Valid redirect URIs* by `https://plantaludum.org/auth/callback` and the three *Valid post
   logout redirect URIs* by `https://plantaludum.org/auth/signed-out`. Save. Then *Credentials*
   → copy *Client Secret*. On the machine, set it in `/etc/plantaludum/web.env`:

   ```sh
   KEYCLOAK_CLIENT_SECRET=<the secret>
   ```

   then apply:

   ```sh
   deploy/stack.sh up -d
   ```

   Open `https://plantaludum.org`, sign in with an account you register, and sign out.
5. **Once the mail works (step 8)**, in the realm `plantaludum`: *Realm settings* → *Login* →
   *Verify email* on, and *Realm settings* → *Security defenses* → *Brute force detection* on.

The same settings from the command line, for points 2, 3 and 4:

```sh
deploy/stack.sh exec keycloak bash
```

```sh
# Inside the container. Use your own account once the first administrator is deleted.
K=/opt/keycloak/bin/kcadm.sh
$K config credentials --server http://localhost:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"

$K update realms/plantaludum \
  -s smtpServer.host=mail -s smtpServer.port=587 \
  -s smtpServer.from=no-reply@plantaludum.org -s smtpServer.fromDisplayName=Plantaludum \
  -s smtpServer.auth=false -s smtpServer.starttls=false -s smtpServer.ssl=false

id=$($K get clients -r plantaludum -q clientId=plantaludum-sync --fields id --format csv --noquotes)
$K get "clients/$id/client-secret" -r plantaludum --fields value

id=$($K get clients -r plantaludum -q clientId=plantaludum-web --fields id --format csv --noquotes)
$K update "clients/$id" -r plantaludum \
  -s 'redirectUris=["https://plantaludum.org/auth/callback"]' \
  -s 'attributes."post.logout.redirect.uris"=https://plantaludum.org/auth/signed-out'
$K get "clients/$id/client-secret" -r plantaludum --fields value
```

## 8. Mail

Follow [Outgoing mail](mail.md):

1. read the DKIM record the mail service created at step 6, and publish it with the SPF, DMARC
   and reverse DNS records;
2. ask Hetzner to open port 25, or set a relay;
3. send a password reset to a mailbox of yours, and check that `Authentication-Results` shows
   `spf=pass`, `dkim=pass` and `dmarc=pass`.

Then turn *Verify email* on (step 7, point 5).

## 9. Load the data

Load the reference data before the service is announced: the first import writes millions of
rows. The order matters ([Imports](../ingestion.md)).

Copy the Catalogue of Life folder and the GBIF archive to `/srv/plantaludum/data` (`DATA_DIR`).
The `tools` service sees that folder at `/data`.

```sh
deploy/stack.sh run --rm tools ingest coldp --path /data/<Catalogue of Life folder>
deploy/stack.sh run --rm tools seed up --type prod
deploy/stack.sh run --rm tools ingest gbif from-zip /data/<GBIF download>.zip
deploy/stack.sh run --rm tools seed status
```

| Command | Loads | Measured on a developer machine |
| --- | --- | --- |
| `ingest coldp` | 494,095 taxa and their common names | 1 min 30 s |
| `seed up --type prod` | The editorial quizzes | 15 s |
| `ingest gbif from-zip` | 2,590,019 observations and 3,163,634 media | 8 min 30 s |

Each command prints its counters and exits with 0 when it succeeded. Afterwards the databases
take 1.8 GB.

Do not run `seed up` without `--type prod`: the demonstration seeders refuse the production
profile.

The API serves requests during the imports. An import that is interrupted can be run again.

## 10. Backups

Make the first backup by hand, install the daily timer, then prove the backup:

```sh
deploy/stack.sh run --rm backup
cp deploy/backup/plantaludum-backup.service deploy/backup/plantaludum-backup.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now plantaludum-backup.timer
deploy/backup/restore-test.sh
```

The first command builds the small backup image from `deploy/backup` before its first run. It
ends with `Backup done`, and the last one with `Restore test passed`. The "Backup
stale" alert recovers within a few minutes. Details in [Backups](backups.md).

## 11. Final checks

1. **The smoke test**, on the machine, with the five public names. Give it your Keycloak
   administrator if you deleted the first one:

   ```sh
   SMOKE_ADMIN_USER=<you> SMOKE_ADMIN_PASSWORD=<password> \
     deploy/local/smoke-test.sh api.plantaludum.org auth.plantaludum.org grafana.plantaludum.org \
     plantaludum.org www.plantaludum.org
   ```

   It checks the status over HTTPS and the HTTP redirection, that a token of this Keycloak is
   accepted and a foreign one refused, that the consoles and the internal routes are refused on
   the public names, that Grafana refuses an anonymous query, that the web app answers in both
   languages and sends a sign-in to this Keycloak, that the `www` name redirects, and that only
   the proxy publishes ports. It ends with `Smoke test passed`.
2. **A port scan from another computer.** Every port must be closed or filtered:

   ```sh
   nmap -Pn -p 5432,9090,3100,3000,8080,8090 <address of the machine>
   ```

3. **Grafana.** Sign in at `https://grafana.plantaludum.org` as `admin`, change the password,
   create your account, and send a test alert: *Alerting* → *Contact points* → `operator-email`
   → *Test* ([Observability](observability.md)).
4. **The backup in the storage**: `deploy/stack.sh run --rm backup restic snapshots` lists it.
5. **The realm**, with the [verification](../keycloak-realm.md#verification) of its page.

The service is ready: the web app is at `https://plantaludum.org`, the API is at
`https://api.plantaludum.org` and the issuer of its tokens is
`https://auth.plantaludum.org/realms/plantaludum`.

## 12. Automatic deployments

From here on, a version is deployed by a promotion, not by hand. Prepare it once:

1. on the machine, create the `deploy` account, its key, the sudo rule, the entry script and the
   deployments log: [Configuration, on the machine](configuration.md#on-the-machine);
2. on GitHub, create the `production` environment with its two secrets and three variables:
   [Configuration, on GitHub](configuration.md#on-github);
3. on GitHub, create the two rulesets and set the default branch:
   [Branches and promotion, settings on GitHub](branching.md#settings-on-github). Push the
   starting tag of the versions and create the ruleset of the version tags:
   [Releases, settings on GitHub](releases.md#settings-on-github);
4. run the *Rollback* workflow with the commit in service and the count `0`. It deploys the
   version that already runs, and proves the key, the entry script and the final check without
   changing anything ([Deploy and roll back](deploy-and-rollback.md#roll-back)).

The next [promotion](branching.md#promote) deploys by itself.

The web app has its own deployment, started by hand from the `web` repository. Prepare it once:

1. on the machine, clone the mirror of `web`, install its entry script and add its key and its
   sudo rule: [Deployment key of the web app](configuration.md#deployment-key-of-the-web-app);
2. on GitHub, create the `production` environment of the `web` repository with its two secrets
   and three variables:
   [On GitHub, in the `web` repository](configuration.md#on-github-in-the-web-repository);
3. start the *Deploy* workflow of the `web` repository with the commit in service. It proves the
   key, the entry script and the final check
   ([Deploy the web app](deploy-and-rollback.md#deploy-the-web-app)).

## Add the web app to a running stack

For a machine that was installed before the stack had the web app. Do every step **before** the
promotion that brings the `web` service: with a value missing, that deployment stops at "start
the services" and names the value.

Until the promotion, the repository of the machine is on a commit without the web app: the file
`deploy/env/web.env.example` and the script `deploy/remote/entry-web.sh` are not there yet. The
commands below take them from `staging`, without changing the checkout.

1. **DNS.** Create the `A` records of `plantaludum.org` and of `www.plantaludum.org`, to the
   address of the machine. Keep the mail records of the domain. Wait until both resolve:

   ```sh
   dig +short plantaludum.org www.plantaludum.org
   ```

2. **`web.env`.** Create it from the example, then set `SESSION_SECRET`
   ([Configuration](configuration.md#webenv)):

   ```sh
   cd /opt/plantaludum/api
   git fetch origin
   git show origin/staging:deploy/env/web.env.example > /etc/plantaludum/web.env
   chmod 600 /etc/plantaludum/web.env
   openssl rand -base64 32
   ```

3. **`stack.env`.** Add the two names and an image of the web app that is published
   ([step 5](#5-the-images) says how to find one):

   ```sh
   WEB_HOSTNAME=plantaludum.org
   WEB_REDIRECT_HOSTNAME=www.plantaludum.org
   WEB_IMAGE=ghcr.io/plantaludum/web:<commit of web>
   ```

4. **The client of the realm.** A realm imported after the client was added to the file has the
   client `plantaludum-web` with development addresses; an older realm does not have it. In the
   console (`ssh -L 8090:localhost:8090 root@<machine>`, then <http://localhost:8090/admin/>):
   - if *Clients* lists `plantaludum-web`, do point 4 of [step 7](#7-realm-settings), without
     its `deploy/stack.sh up -d`;
   - if not, create it:
     [Keycloak realm, existing production server](../keycloak-realm.md#existing-production-server).

   Either way, write its secret in `KEYCLOAK_CLIENT_SECRET` of `/etc/plantaludum/web.env`.
5. **The deployment key of the web app**, on the machine and on GitHub:
   [Deployment key of the web app](configuration.md#deployment-key-of-the-web-app). Take the two
   files from `staging`:

   ```sh
   git show origin/staging:deploy/remote/sudoers.example > /tmp/plantaludum-sudoers
   git show origin/staging:deploy/remote/entry-web.sh > /tmp/plantaludum-deploy-web
   visudo -cf /tmp/plantaludum-sudoers
   install -m 440 -o root -g root /tmp/plantaludum-sudoers /etc/sudoers.d/plantaludum-deploy
   install -m 755 -o root -g root /tmp/plantaludum-deploy-web /usr/local/sbin/plantaludum-deploy-web
   git clone --bare https://github.com/plantaludum/web.git /opt/plantaludum/web.git
   ```

   The older scripts ignore the new file, the new values and the second key: until the
   promotion, the stack runs as before.
6. **Promote** ([Branches and promotion](branching.md#promote)). The deployment starts the web
   app with the image of point 3, and the proxy obtains the two certificates.
7. **Check.** Run the smoke test with the five names ([step 11](#11-final-checks)), sign in and
   sign out at `https://plantaludum.org`, then start the *Deploy* workflow of the `web`
   repository once ([Deploy the web app](deploy-and-rollback.md#deploy-the-web-app)).

To go back: a [rollback](deploy-and-rollback.md#roll-back) of the API to a commit that predates
the web app runs a Compose file without the `web` service. The web app stops and its two names
answer nothing; the API, Keycloak and Grafana are as before. What this page added to the machine
stays, unused.

## Afterwards

| To | See |
| --- | --- |
| Deploy another version | [Branches and promotion](branching.md#promote) |
| Deploy another version of the web app, or put a previous one back | [Deploy the web app](deploy-and-rollback.md#deploy-the-web-app) |
| Follow a deployment, or go back to a previous version | [Deploy and roll back](deploy-and-rollback.md) |
| Change a value of `/etc/plantaludum` | [Configuration, apply a change](configuration.md#apply-a-change) |
| React to an alert | [Observability, what to do](observability.md#what-to-do) |
| Restore | [Backups, restore](backups.md#restore) |
| Refresh the imported data | [Imports](../ingestion.md) and [enrichment](../enrichment.md), through `deploy/stack.sh run --rm tools …` |
| Change a realm setting | [Keycloak realm](../keycloak-realm.md#existing-production-server) |

After a reboot of the machine, Docker starts every service again by itself.
