# Deploy and roll back

A push to `main` deploys its commit to the production machine, without any other action. A push
to `main` is a [promotion](branching.md#promote). This page says what a deployment does, where
to follow it, what to do when it fails, and how to go back to a previous version.

## What a deployment does

The workflow [`.github/workflows/deploy.yml`](../../.github/workflows/deploy.yml) runs on a
runner of GitHub. It holds one job, in the `production` environment:

| Step of the job | What it does |
| --- | --- |
| Write the deployment key | Writes the key and the host key of the machine, from the secrets of the environment |
| Deploy on the machine | Opens an SSH connection and asks for `deploy <commit>`. The log of the step is the output of the machine |
| Check the commit the API announces | Reads `/actuator/info` on the public address until it returns the commit, for one minute at most, then prints the answer, which holds the version |

The job checks out nothing: no file of the repository runs on the runner that holds the key.

On the machine, the key can start one program only, the entry script
[`deploy/remote/entry.sh`](../../deploy/remote/entry.sh), installed as
`/usr/local/sbin/plantaludum-deploy` ([Configuration](configuration.md#automatic-deployments)).
It refuses anything that is not a deployment or a rollback of a full commit hash, waits for a
deployment that is already running, updates `/opt/plantaludum/api`, refuses a commit that `main`
does not hold, checks that commit out, and starts its
[`deploy/deploy.sh`](../../deploy/deploy.sh). That script runs these steps, and names each one
in the log with a line that starts with `==`:

| Step of the script | What it does | If it fails |
| --- | --- | --- |
| pull the images | Writes the two image names of the commit in `stack.env` and pulls them | `stack.env` names the previous images again. Nothing was restarted |
| apply the pending schema migrations | Runs the `migrate` command of the new image | `stack.env` names the previous images again. The API that was running still runs. The change sets before the failing one stay applied |
| start the services | `deploy/stack.sh up -d`: Compose recreates the services whose image changed, the API and Keycloak | The services are in the state Compose left them |
| wait for the API | Waits until the API and Keycloak are healthy and the API announces the commit, for 5 minutes at most | The new version stays in place. The log shows the state of the services and the last 100 log lines of the API |

The deployment builds nothing: the images were published when the commit was pushed to
`staging`. The API and Keycloak restart, so each one is unavailable for the time of its start.

The script ends with `Done: <commit> is in service.` and the status 0 only when the last step
succeeded. Any other end is a status other than zero, a line `FAILED at step: <step>`, and a red
job on GitHub. A failed deployment is never undone by itself: what to do next depends on the
step and on the migrations, so an operator decides.

Deployments and rollbacks run one at a time. On GitHub, a deployment that is running is never
cancelled, and the next one waits for it. If several wait, GitHub keeps the latest one only. On
the machine, the entry script holds a lock for the whole run.

## Follow a deployment

On GitHub: *Actions* → *Deploy*, then the run of the commit. With the command line:

```sh
gh run list --workflow deploy.yml --limit 5
gh run watch <run id>
```

From any computer, the version in service:

```sh
curl -s https://api.plantaludum.org/actuator/info
```

The answer holds the version and the commit. After the promotion of a
[release](releases.md), the version is the one of the release, such as `0.22.0`. A version
that ends with `+` and a commit, such as `0.22.0+4f2a91c`, is a commit that is not a release.

On the machine, the [deployments log](#the-deployments-log) and the state of the services:

```sh
tail /var/log/plantaludum-deployments.log
deploy/stack.sh ps --all
```

## When a deployment fails

Open the failed run, then the step in red. In *Deploy on the machine*, read the line
`FAILED at step:` at the end of the log, and the output above it.

| Where it failed | What production runs | What to do |
| --- | --- | --- |
| *Write the deployment key* or the SSH connection (`Permission denied`, `Host key verification failed`, a timeout) | The previous version, untouched | Check the secrets and the variables of the environment, and the account on the machine ([Configuration](configuration.md#automatic-deployments)). Then run the job again |
| `Refused:` | The previous version, untouched | The entry script says why. A commit that is "not a commit of the production branch" means the clone of the machine could not see it: check `git -C /opt/plantaludum/api fetch origin` on the machine |
| pull the images | The previous version, untouched | The images of the commit are missing: check the `publish` check of the commit, publish them ([Publish the images](continuous-integration.md#publish-the-images)), then run the job again |
| apply the pending schema migrations | The previous API, on a schema where the change sets before the failing one are applied | The log names the failing change set. Read its entry in [Schema migrations](../liquibase-notes.md): if the previous API cannot run on the partly migrated schema, roll the applied change sets back with [`migrate rollback`](#roll-back-by-hand). Fix the migration on `staging`, then promote the fix |
| start the services | Depends on the service that failed | `deploy/stack.sh ps --all` and `deploy/stack.sh logs <service>` on the machine |
| wait for the API | The new version, which is not healthy or does not answer | Read the log lines of the API in the run. To put the previous version back, [roll back](#roll-back) |
| *Check the commit the API announces* | The new version, healthy on the machine | The public address does not reach it: the proxy or DNS. `deploy/stack.sh logs proxy` on the machine |

To run a failed job again: *Re-run jobs* on the run, or `gh run rerun <run id>`. A deployment of
the same commit can run any number of times.

## Roll back

The workflow [`.github/workflows/rollback.yml`](../../.github/workflows/rollback.yml) puts a
previous commit of `main` back into service. It is started by hand:

1. on GitHub, *Actions* → *Rollback* → *Run workflow*. Keep the branch `main`: the environment
   gives its key to runs of `main` only;
2. fill the inputs below, then *Run workflow*.

With the command line:

```sh
gh workflow run rollback.yml --ref main \
  -f commit=<commit> -f schema_rollback_count=0 -f schema_order=after-api
```

| Input | Value |
| --- | --- |
| `commit` | The full hash of the commit to return to. The deployments log and the history of the *Deploy* workflow give the previous one. For a released version, see [The commit of a version](#the-commit-of-a-version) |
| `schema_rollback_count` | The number of schema change sets to roll back. `0`, the default, leaves the schema as it is |
| `schema_order` | `after-api` (default): the previous API is put back first, then the schema is rolled back. `before-api`: the schema is rolled back first |

The workflow ends in success only when the API is healthy and announces `commit`. It refuses a
commit that `main` does not hold, and a commit whose images were never published: production is
then unchanged.

### The commit of a version

Each release has a tag `vX.Y.Z` on the commit that was promoted
([Releases](releases.md#what-the-publication-does)). To go back to a version, give the commit
of its tag, `0.22.0` here:

```sh
git fetch origin --tags
git rev-parse 'v0.22.0^{commit}'
```

The versions and what each one changed are in the [changelog](../../CHANGELOG.md) and in the
releases of the repository on GitHub: `gh release list`.

A rollback moves neither `main` nor a tag, and it publishes nothing: the version that is put
back is announced again on `/actuator/info`.

### The count and the order

Both come from [Schema migrations](../liquibase-notes.md), which has one entry per migration.

1. List the change sets that the version in service applied and that the version to return to
   does not have. On the machine, the `migrate status` of the image to return to cannot list
   them, so read the changelogs: the commits between the two versions that touch
   `**/db/changelog/**`.

   ```sh
   git log --oneline <commit to return to>..<commit in service> -- '**/db/changelog/**'
   ```

2. `schema_rollback_count` is the number of these change sets. They are the last ones applied,
   and the rollback takes them from the last one.
3. Read the "Rollback" and "Deployment order" of each entry. An entry that says to roll back
   **after** the previous API is redeployed gives `after-api`. An entry that says to roll back
   first, **then** to redeploy the previous code, gives `before-api`.
4. If the entries disagree, or if one says that data is lost, do not use one run for all of
   them: decide per migration, and roll back in several runs or [by hand](#roll-back-by-hand).

With no migration between the two versions, keep `0`.

What a rollback run does on the machine, in each order:

| `after-api` | `before-api` |
| --- | --- |
| 1. pull the images of the commit | 1. pull the images of the commit |
| 2. run `migrate` of the previous image, which finds nothing to apply | 2. roll the schema back |
| 3. start the services and wait for the API | 3. run `migrate` of the previous image |
| 4. roll the schema back | 4. start the services and wait for the API |

The schema rollback always runs with the image that was in service when the run started: only
its changelog holds the change sets to roll back. A schema rollback that fails ends the run in
error and names the change set.

With `before-api`, the newer API runs on the older schema between steps 2 and 4. The entry of
the migration describes that window.

### After a rollback

A rollback does not move `main`: `main` still points to the commit that was rolled back, and the
next promotion deploys the newer code again. So fix forward through `staging`:

1. on `staging`, revert the faulty commits or fix them. A revert follows the
   [commit rule](continuous-integration.md#the-commit-rule): `revert: <subject of the commit>`;
2. [prepare a release](releases.md#prepare-a-release), wait for its checks, then
   [promote](branching.md#promote) it.

Until then, do not promote.

### A commit older than the deployment script

The workflow can only return to a commit that holds `deploy/deploy.sh`. For an older one, the
entry script says so and changes nothing. Put that version back by hand, as
[Configuration, apply a change](configuration.md#apply-a-change) describes.

### Roll back by hand

On the machine, the same commands the script runs:

```sh
deploy/stack.sh run --rm migrate migrate status
deploy/stack.sh run --rm migrate migrate rollback --count <n>
```

They use the image that `stack.env` names. To roll back with another image, the one that holds
the change sets, give it for that command only:

```sh
API_IMAGE=ghcr.io/plantaludum/api:<commit> deploy/stack.sh run --rm migrate migrate rollback --count <n>
```

## The deployments log

`/var/log/plantaludum-deployments.log` on the machine holds one line per run of the deployment
script, written at its end:

```
2026-12-27T14:02:11Z deploy 2222222222222222222222222222222222222222 success
2026-12-27T14:31:40Z deploy 3333333333333333333333333333333333333333 failed:apply-the-pending-schema-migrations
2026-12-27T14:40:02Z rollback 1111111111111111111111111111111111111111 success schema=1,after-api
```

The fields are the time (UTC), the action, the commit, and the result: `success`, or `failed:`
with the step. A rollback adds the schema count and the order. The last `success` line names the
version in service, and the one before it the previous version. A request that the entry script
refused is not in the log: the deployment script never started.

## The entry script

`/usr/local/sbin/plantaludum-deploy` is a copy of `deploy/remote/entry.sh`, installed by hand. A
deployment does not update it: it is the program that decides what the key may ask for, so it
does not come from the commit being deployed.

Install it again when `deploy/remote/entry.sh` changed on `main`. On the machine, after a
deployment of that commit:

```sh
cmp /opt/plantaludum/api/deploy/remote/entry.sh /usr/local/sbin/plantaludum-deploy ||
  install -m 755 -o root -g root /opt/plantaludum/api/deploy/remote/entry.sh /usr/local/sbin/plantaludum-deploy
```

The steps of a deployment live in `deploy/deploy.sh`, which each deployment takes from its own
commit.

## Rehearse

The [local variant](../../deploy/local/README.md#rehearse-a-deployment) runs `deploy/deploy.sh`
on a developer machine, with images pushed to a local registry: a deployment, a rollback in
both orders, and each failure of the table above.

Measured there on 2026-12-27, with the images already on the machine:

| Run | Duration |
| --- | --- |
| A deployment, or a rollback without schema change | 25 to 50 s |
| From the start of the services to a healthy API that announces the commit | 15 to 30 s |
| A missing image | 1 s |
| A failing migration | 8 s |

The limit of 5 minutes of the wait leaves room for a slower machine and for the pull of the
images. The lines of a successful deployment, in the log of the run:

```
deploy 2222222222222222222222222222222222222222
In service before: ghcr.io/plantaludum/api:1111111111111111111111111111111111111111

== pull the images of 2222222222222222222222222222222222222222
== apply the pending schema migrations
applied_count  0
== start the services
== wait for the API to be healthy and to announce 2222222222222222222222222222222222222222
api: starting, keycloak: starting, announced commit: none
api: healthy, keycloak: healthy, announced commit: 2222222222222222222222222222222222222222

Done: 2222222222222222222222222222222222222222 is in service.
```
