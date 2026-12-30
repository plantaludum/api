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
| `web.env` | Secrets of the web app | Yes |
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
| `AUTH_HOSTNAME` | Yes | `proxy`, `keycloak`, `api`, `web` | Public name of Keycloak. It is also the issuer of the tokens the API accepts, and the address the web app signs in with |
| `GRAFANA_HOSTNAME` | Yes | `proxy`, `grafana` | Public name of Grafana |
| `WEB_HOSTNAME` | Yes | `proxy`, `web` | Public name of the web app, `plantaludum.org`. The web app builds its own addresses from it, and the return addresses of its client in the realm hold it ([Keycloak realm](../keycloak-realm.md#client-of-the-web-app-in-production)) |
| `WEB_REDIRECT_HOSTNAME` | Yes | `proxy` | Name that only redirects to `WEB_HOSTNAME`, `www.plantaludum.org`. The web app never sees it |
| `ACME_EMAIL` | Yes | `proxy` | Address the certificate authority writes to |
| `API_IMAGE` | Yes | `api`, `migrate`, `tools` | Image of the API, `ghcr.io/plantaludum/api:<commit>`. A deployment writes the tag |
| `KEYCLOAK_IMAGE` | Yes | `keycloak` | Image of Keycloak, `ghcr.io/plantaludum/keycloak:<commit>`. A deployment writes the tag |
| `WEB_IMAGE` | Yes | `web` | Image of the web app, `ghcr.io/plantaludum/web:<commit>`, where the commit is one of the `web` repository. Only a [deployment of the web app](deploy-and-rollback.md#deploy-the-web-app) writes the tag: a deployment or a rollback of the API keeps it |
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

## `web.env`

Both values are required: Compose stops with the name of the one that is empty.

| Variable | Required | Read by | Meaning |
| --- | --- | --- | --- |
| `KEYCLOAK_CLIENT_SECRET` | Yes | `web` | Secret of the client `plantaludum-web` of the realm. Keycloak generates it; read it in the console ([Keycloak realm](../keycloak-realm.md#client-of-the-web-app-in-production)). With a wrong value the web app serves guests and nobody can sign in |
| `SESSION_SECRET` | Yes | `web` | Key that encrypts the tokens in the session file and seals the cookies of a sign-in: at least 32 random bytes in base64. Make one with `openssl rand -base64 32`. The web app refuses to start with a shorter value. A new value signs every user out |

The Compose file sets the rest itself: the public address of the web app, the address of the
API inside the stack, the address of the realm, and the header the web app reads the address of
a visitor from ([Architecture](architecture.md#the-web-app)).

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

## Automatic deployments

A push to `main` deploys from a runner of GitHub, over SSH
([Deploy and roll back](deploy-and-rollback.md)). This needs an account and a key on the
machine, and a few values on GitHub. Nothing of it is in `/etc/plantaludum`.

The web app is deployed the same way from the `web` repository, with a key of its own:
[Deployment key of the web app](#deployment-key-of-the-web-app).

### On the machine

| What | Where | Role |
| --- | --- | --- |
| The `deploy` account | A system user without a password | The only account the key signs in to. It owns no file of the stack and cannot read `/etc/plantaludum` |
| The public key | `/home/deploy/.ssh/authorized_keys` | One line, as [`authorized_keys.example`](../../deploy/remote/authorized_keys.example). `restrict` refuses a terminal and every forwarding. `command=` replaces anything the holder of the key asks for, a shell or a file transfer included, by the entry script |
| The sudo rule | `/etc/sudoers.d/plantaludum-deploy` | A copy of [`sudoers.example`](../../deploy/remote/sudoers.example). `deploy` may run the entry script as `root`, without an argument, and nothing else |
| The entry script | `/usr/local/sbin/plantaludum-deploy` | A copy of [`entry.sh`](../../deploy/remote/entry.sh), owned by `root`. It accepts `deploy <commit>` and `rollback <commit> <count> <order>` for a commit of `main`, and refuses the rest without executing it |
| The deployments log | `/var/log/plantaludum-deployments.log` | One line per deployment ([the deployments log](deploy-and-rollback.md#the-deployments-log)) |

So a leaked key can deploy or roll back a commit that is already on `main`, and nothing more:
it opens no shell, reads no file, and forwards no port.

Create the key on your computer. It has no passphrase, because a workflow uses it:

```sh
ssh-keygen -t ed25519 -N "" -C plantaludum-deploy -f plantaludum-deploy
```

On the machine, as `root`, from `/opt/plantaludum/api` on a commit that holds `deploy/remote`:

```sh
apt install -y sudo
adduser --disabled-password --gecos "" deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
install -m 600 -o deploy -g deploy /dev/null /home/deploy/.ssh/authorized_keys
visudo -cf deploy/remote/sudoers.example
install -m 440 -o root -g root deploy/remote/sudoers.example /etc/sudoers.d/plantaludum-deploy
install -m 755 -o root -g root deploy/remote/entry.sh /usr/local/sbin/plantaludum-deploy
install -m 640 -o root -g root /dev/null /var/log/plantaludum-deployments.log
```

Then write the one line of `/home/deploy/.ssh/authorized_keys`, with the content of
`plantaludum-deploy.pub` after the options:

```
restrict,command="sudo -n /usr/local/sbin/plantaludum-deploy" ssh-ed25519 AAAA… plantaludum-deploy
```

Check from your computer that the key runs nothing else. Each command must answer `Refused:`
and end with the status 2:

```sh
ssh -i plantaludum-deploy deploy@<machine>
ssh -i plantaludum-deploy deploy@<machine> sh
ssh -i plantaludum-deploy deploy@<machine> 'deploy $(id)'
```

### On GitHub

In the settings of the repository, *Environments* → *New environment* → `production`. Under
*Deployment branches and tags*, choose *Selected branches and tags* and add `main` only: a run
of another branch, or of a pull request, then never receives the values below, whatever its
workflow file says.

| Name | Kind | Content |
| --- | --- | --- |
| `DEPLOY_SSH_KEY` | Secret | The private key, the whole file `plantaludum-deploy` |
| `DEPLOY_KNOWN_HOSTS` | Secret | The host key of the machine, as a `known_hosts` line. The workflows refuse a machine that presents another key |
| `DEPLOY_HOST` | Variable | The name or the address of the machine, as written in `DEPLOY_KNOWN_HOSTS` |
| `DEPLOY_USER` | Variable | `deploy` |
| `API_URL` | Variable | The public address of the API, `https://api.plantaludum.org`. The workflows read `/actuator/info` there at the end |

[`deploy.yml`](../../.github/workflows/deploy.yml) and
[`rollback.yml`](../../.github/workflows/rollback.yml) are the only workflows that name the
environment.

Get the `known_hosts` line from your computer, and compare its fingerprint with the one the
machine prints, so that the pinned key is the one of the machine:

```sh
ssh-keyscan -t ed25519 <machine> > plantaludum-known-hosts
ssh-keygen -lf plantaludum-known-hosts
ssh root@<machine> ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
```

Then delete the private key from your computer: GitHub holds the only copy that is used.

### Renew the key

Renew it when it may have leaked, and when a person who could read it leaves.

1. Create a new key pair, as above.
2. On the machine, replace the line of `/home/deploy/.ssh/authorized_keys` by the new public
   key with the same options. The old key stops working at once.
3. On GitHub, replace the secret `DEPLOY_SSH_KEY`.
4. Run the last *Deploy* run again: it deploys the commit that is already in service, and
   proves the new key.

If the machine was reinstalled, its host key changed: replace `DEPLOY_KNOWN_HOSTS` too.

## Deployment key of the web app

A maintainer deploys the web app with a manual workflow of the `web` repository
([Deploy the web app](deploy-and-rollback.md#deploy-the-web-app)). That repository has its own
key, which reaches its own entry script.

### On the machine

| What | Where | Role |
| --- | --- | --- |
| The public key | A second line of `/home/deploy/.ssh/authorized_keys` | As the second line of [`authorized_keys.example`](../../deploy/remote/authorized_keys.example): the same restrictions, and `command=` names the entry script of the web app |
| The sudo rule | A second line of `/etc/sudoers.d/plantaludum-deploy` | As [`sudoers.example`](../../deploy/remote/sudoers.example). `deploy` may run the entry script of the web app as `root`, without an argument |
| The entry script | `/usr/local/sbin/plantaludum-deploy-web` | A copy of [`entry-web.sh`](../../deploy/remote/entry-web.sh), owned by `root`. It accepts `deploy-web <commit>` for a commit of `main` of the `web` repository, and refuses the rest without executing it |
| The mirror of `web` | `/opt/plantaludum/web.git` | A bare clone of the public `web` repository. The entry script updates it and checks there that `main` holds the commit, so the machine does not trust the workflow for it. The repository is public: the fetch needs no account |

Each key reaches one script. So the key of `web` can put a commit of `main` of `web` into
service, and nothing more: it cannot deploy or roll back the API, open a shell, read a file or
forward a port. The key of `api` cannot deploy the web app. A leak of the secret of one
repository does not touch the service of the other.

Both scripts take the same lock: a deployment of the web app waits for a deployment of the API
that runs, and the reverse.

Create the key on your computer:

```sh
ssh-keygen -t ed25519 -N "" -C plantaludum-deploy-web -f plantaludum-deploy-web
```

On the machine, as `root`, from `/opt/plantaludum/api` on a commit that holds
`deploy/remote/entry-web.sh`:

```sh
git clone --bare https://github.com/plantaludum/web.git /opt/plantaludum/web.git
visudo -cf deploy/remote/sudoers.example
install -m 440 -o root -g root deploy/remote/sudoers.example /etc/sudoers.d/plantaludum-deploy
install -m 755 -o root -g root deploy/remote/entry-web.sh /usr/local/sbin/plantaludum-deploy-web
```

Then add a second line to `/home/deploy/.ssh/authorized_keys`, with the content of
`plantaludum-deploy-web.pub` after the options:

```
restrict,command="sudo -n /usr/local/sbin/plantaludum-deploy-web" ssh-ed25519 AAAA… plantaludum-deploy-web
```

Check from your computer that the key runs nothing else. Each command must answer `Refused:`
and end with the status 2. The last two are the requests of the other key:

```sh
ssh -i plantaludum-deploy-web deploy@<machine>
ssh -i plantaludum-deploy-web deploy@<machine> sh
ssh -i plantaludum-deploy-web deploy@<machine> 'deploy-web $(id)'
ssh -i plantaludum-deploy-web deploy@<machine> "deploy $(git rev-parse origin/main)"
ssh -i plantaludum-deploy-web deploy@<machine> "rollback $(git rev-parse origin/main) 0 after-api"
```

The entry script is a copy: install it again when a release changes
`deploy/remote/entry-web.sh`.

### On GitHub, in the `web` repository

In the settings of the `web` repository, create the environment `production` and restrict it to
`main`, as [above](#on-github). Its values:

| Name | Kind | Content |
| --- | --- | --- |
| `DEPLOY_SSH_KEY` | Secret | The private key, the whole file `plantaludum-deploy-web` |
| `DEPLOY_KNOWN_HOSTS` | Secret | The host key of the machine, as a `known_hosts` line: the same line as in the `api` repository |
| `DEPLOY_HOST` | Variable | The name or the address of the machine, as written in `DEPLOY_KNOWN_HOSTS` |
| `DEPLOY_USER` | Variable | `deploy` |
| `WEB_URL` | Variable | The public address of the web app, `https://plantaludum.org`. The workflow reads `/version` there at the end |

`deploy.yml` of the `web` repository is the only workflow that names the environment. The page
`docs/delivery/deployment.md` of that repository describes it.

Then delete the private key from your computer. Renew this key as
[the key of the API](#renew-the-key): replace its line on the machine and the secret of the
`web` repository, then start the deployment workflow of `web` once with the commit that is in
service.

## Keep a copy

A backup holds the databases only. Keep outside the machine, in a password manager:

- `RESTIC_REPOSITORY`, `RESTIC_PASSWORD` and the SSH key of `backup-ssh/`. **Without the
  password, no backup can be read.**
- The other files of `/etc/plantaludum`. They can be written again, but the passwords of
  `postgres.env` must then be changed in the restored databases, and a new `SESSION_SECRET` in
  `web.env` signs every user of the web app out.
- The DKIM key of `dkim/`. A new key works as soon as its DNS record is published.

## Apply a change

Edit the file, then run:

```sh
deploy/stack.sh up -d
```

Compose recreates only the services whose configuration changed.

Another version is not deployed this way: a [promotion](branching.md#promote) deploys it, and
the [rollback workflow](deploy-and-rollback.md#roll-back) goes back to a previous one. Both
write `API_IMAGE` and `KEYCLOAK_IMAGE` in `stack.env` themselves. The
[deployment of the web app](deploy-and-rollback.md#deploy-the-web-app) writes `WEB_IMAGE`.

The manual way remains for a commit that predates the deployment script, and for a machine
without automatic deployments:

1. set both image tags to the commit in `stack.env`;
2. put the clone of the machine on that commit, so that the Compose file matches the images:
   `git fetch && git checkout <commit>`;
3. run `deploy/stack.sh up -d`.

A schema migration is rolled back as its entry in [Schema migrations](../liquibase-notes.md)
describes, with [`migrate rollback`](deploy-and-rollback.md#roll-back-by-hand).
