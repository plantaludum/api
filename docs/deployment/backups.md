# Backups

Once a day the stack dumps its two databases to a storage outside the machine. This page says what
is saved, where, and how to restore it.

## What is backed up

| Saved | Content |
| --- | --- |
| Database `plantaludum` | Everything the API stores: accounts profiles, quizzes, games, the species referential, the observations and their photo addresses |
| Database `keycloak` | The realm with its settings, the accounts and their passwords, the signing keys, the secret of the sync client |

Both databases are dumped whole, in one snapshot. A restore therefore needs no import: the
species and the observations come back with the rest, and the accounts of Keycloak match the
profiles of the API because both dumps are of the same run.

Not saved, because they can be made again:

- the files of `/etc/plantaludum` and the DKIM key: kept by the operator
  ([Configuration](configuration.md#keep-a-copy));
- the certificates (the proxy asks for new ones);
- the metrics, the logs and the Grafana accounts;
- the sessions of the web app (the volume `web_sessions`). A session holds nothing that cannot be
  made again: a user without it is a guest, and signs in again. A backup of the sessions would
  store the tokens of the users outside the machine, encrypted, for no benefit.

## How it works

The `backup` service ([`deploy/backup`](../../deploy/backup)) holds the PostgreSQL 17 client and
[restic](https://restic.net). One run of [`backup.sh`](../../deploy/backup/backup.sh):

1. checks that the repository answers, and creates it at the first run;
2. dumps each database with `pg_dump` in the custom format;
3. stores the two dumps as one restic snapshot. restic encrypts on the machine, and uploads only
   the parts that changed since the previous snapshot;
4. removes the snapshots the retention no longer keeps;
5. writes the time of its success, which the "Backup stale" alert reads
   ([Observability](observability.md#alerts)).

Any failure ends the run with a status other than zero and leaves the time of the last success
unchanged. The alert then fires 36 hours after the last backup that worked.

Run one by hand at any time:

```sh
deploy/stack.sh run --rm backup
```

### Retention

| Kept | Snapshots |
| --- | --- |
| Daily | The last 7 |
| Weekly | The last 4 |
| Monthly | The last 6 |

### Measured size and duration

Measured on a developer machine with the whole reference data loaded: 494,095 taxa, 2,590,128
observations and 3,163,958 media.

| | |
| --- | --- |
| Size of the databases on disk | 1.8 GB |
| Size of one backup (the dumps are compressed) | 240 MB |
| Duration of a backup | 30 s |
| Duration of a restore | 1 min |
| Duration of the restore test | 1 min |

Six months of retention hold 17 snapshots. Most of the data changes rarely, so the repository
grows far less than 17 times the size of one backup. Plan 10 GB, and read the real size with
`deploy/stack.sh run --rm backup restic stats --mode raw-data`.

## The storage

The repository must be outside the machine: a backup on the same disk is lost with it. The
scripts work with any location restic supports. Two are prepared.

### Recommended: a Hetzner Storage Box, over SFTP

It is in the same company as the machine and is paid by size: the smallest one (BX11, 1 TB) is
far more than enough.

1. Order a Storage Box in the Hetzner console. In its settings, turn on *SSH support* and
   *External reachability*. Note its user, such as `u123456`.
2. On the machine, create a key for the backup, without a passphrase:

   ```sh
   sudo ssh-keygen -t ed25519 -N '' -C plantaludum-backup -f /etc/plantaludum/backup-ssh/id_ed25519
   ```

3. Install the public key on the Storage Box (its password is asked once), and record the key of
   the host:

   ```sh
   sudo cat /etc/plantaludum/backup-ssh/id_ed25519.pub | \
     ssh -p 23 u123456@u123456.your-storagebox.de install-ssh-key
   ssh-keyscan -p 23 u123456.your-storagebox.de | sudo tee /etc/plantaludum/backup-ssh/known_hosts
   ```

4. Write `/etc/plantaludum/backup-ssh/config`. A Storage Box takes SSH keys on port 23:

   ```
   Host u123456.your-storagebox.de
     User u123456
     Port 23
     IdentityFile /root/.ssh/id_ed25519
   ```

   Then `sudo chmod 600 /etc/plantaludum/backup-ssh/*`.
5. In `/etc/plantaludum/backup.env`:

   ```sh
   RESTIC_REPOSITORY=sftp:u123456.your-storagebox.de:plantaludum
   RESTIC_PASSWORD=<openssl rand -hex 32>
   ```

The backup refuses a host whose key is not in `known_hosts`.

### Alternative: an S3 bucket

```sh
RESTIC_REPOSITORY=s3:https://<endpoint>/<bucket>
RESTIC_PASSWORD=<openssl rand -hex 32>
AWS_ACCESS_KEY_ID=<key>
AWS_SECRET_ACCESS_KEY=<secret>
```

`backup-ssh/` stays empty.

### The restic password

`RESTIC_PASSWORD` encrypts the repository. **Without it, no backup can be read, by anyone.** Keep
a copy outside the machine, with the address of the repository and the SSH key, in a password
manager. A machine that burned takes its `backup.env` with it.

## The daily run

A systemd timer of the host starts the backup every day at 03:30. The units are in
`deploy/backup`, and expect the repository in `/opt/plantaludum/api`:

```sh
sudo cp deploy/backup/plantaludum-backup.service deploy/backup/plantaludum-backup.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now plantaludum-backup.timer
```

For another path, change `ExecStart` in the copied service.

```sh
systemctl list-timers plantaludum-backup.timer     # next run
sudo systemctl start plantaludum-backup.service    # run now
journalctl -u plantaludum-backup.service -n 50     # output of the last run
```

A run missed while the machine was off starts at the next boot.

## Check that a backup can be restored

A backup that was never restored is a hope. The restore test proves the latest one without
touching the databases in use:

```sh
deploy/backup/restore-test.sh
```

It starts a temporary PostgreSQL container, restores the latest snapshot into it, checks that the
main tables of both databases hold rows, then removes the container and its data. It exits with a
status other than zero when anything fails. It needs as much free disk as the databases.

Run it after the first backup, then once a month, and after each change to the backup.

## Restore

`restore.sh` drops each database and creates it again from a snapshot. It asks for `--yes`.

List the snapshots:

```sh
deploy/stack.sh run --rm backup restic snapshots
```

### On the machine

To go back to a backup on a machine that still runs:

```sh
deploy/stack.sh stop api keycloak
deploy/stack.sh run --rm backup restore.sh --yes            # the latest snapshot
deploy/stack.sh run --rm backup restore.sh --yes 2e71ad6a   # or a given one
deploy/stack.sh up -d
```

What was written after the backup is lost. A newer image applies its pending migrations to the
restored database at the start.

The sessions of the web app are not restored: the volume `web_sessions` keeps what it holds.
Keycloak is back in the state of the backup, so it no longer knows a sign-in made after the
backup. A user of the web app who signed in after the backup becomes a guest at their next
request to the API, and signs in again. Nothing else is lost for them.

### On a blank machine

1. Prepare the machine as in [First deployment](first-deployment.md), steps 1 to 5: Docker, the
   repository, DNS, and the files of `/etc/plantaludum` from the copy of the operator. The
   repository address, the restic password and the SSH key must be those of the lost machine.
   Any image tag at least as recent as the one of the lost machine works.
2. Start PostgreSQL alone. On its empty volume it creates the roles and two empty databases:

   ```sh
   deploy/stack.sh up -d postgres
   ```

3. Restore, then start everything:

   ```sh
   deploy/stack.sh run --rm backup restore.sh --yes
   deploy/stack.sh up -d
   ```

4. Check with the smoke test of [First deployment](first-deployment.md#11-final-checks), and
   sign in with an existing account.

The web app starts with an empty `web_sessions` volume: every user of the web app is a guest
and signs in again, with the account the backup holds.

Do **not** run `ingest` or `seed`: the data is in the backup. The realm import does nothing
either, because the restored database already holds the realm.

The passwords of the database roles are those of the new `postgres.env`: the roles are created by
the machine, not by the backup.

Install the backup timer again, and publish the DNS record of the DKIM key if the key is new
([Outgoing mail](mail.md#the-dkim-key)).
