# Local variant of the production stack

The production stack of [`deploy/compose.yaml`](../compose.yaml), on your own computer: the same
services, networks and proxy rules, under `*.localhost` names. Use it to check a change to the
stack, and to rehearse [First deployment](../../docs/deployment/first-deployment.md) before
doing it on a real machine.

It is not the development environment: to work on the API, use `dev/docker-compose.yaml`
([README](../../README.md#run-locally)). Both can run at the same time.

## What differs from production

| | Production | Local variant |
| --- | --- | --- |
| Compose project | `plantaludum-prod` | `plantaludum-local` |
| Names | `api.`, `auth.`, `grafana.plantaludum.org` | `api.localhost`, `auth.localhost`, `grafana.localhost` |
| Certificates | A public authority | The own authority of the proxy |
| Images of the API and Keycloak | Pulled from the registry | Built on your computer |
| Configuration | `/etc/plantaludum` | `deploy/local/env`, generated and git-ignored |
| Mail | Delivered to the Internet | Caught by a local page, <http://localhost:8025> |
| Backup storage | Outside the machine | The folder `deploy/local/env/backup-repository` |

Everything else is the production file. The override is
[`compose.override.yaml`](compose.override.yaml).

## Requirements

- Docker with 8 GB of memory.
- Ports 80, 443, 8090 and 8025 free.
- A GitHub token that reads packages, in `GITHUB_TOKEN`. Both images download a package from GitHub
  Packages: the GBIF client for the API image, the components of the login theme for the Keycloak
  image. It is the token of your `~/.m2/settings.xml` ([README](../../README.md#run-locally)).

Run every command from the root of the repository.

## Start

```sh
deploy/local/init-env.sh
export GITHUB_TOKEN=<token>
LOCAL_VERSION=$(git rev-parse --short HEAD) LOCAL_COMMIT=$(git rev-parse HEAD) \
  deploy/local/stack.sh build api keycloak
deploy/local/stack.sh up -d
deploy/local/smoke-test.sh
```

- `init-env.sh` writes `deploy/local/env` from the examples of `deploy/env`, with random
  passwords. It keeps an existing folder.
- The build takes about ten minutes the first time.
- `deploy/local/stack.sh` is `docker compose` on the local variant: it takes the same arguments
  (`ps`, `logs api`, `down`).
- The smoke test ends with `Smoke test passed`.

| Address | |
| --- | --- |
| <https://api.localhost/api/v1/status> | The API |
| <https://auth.localhost/realms/plantaludum/account/> | Keycloak |
| <https://grafana.localhost> | Grafana: `admin`, password `GRAFANA_ADMIN_PASSWORD` of `deploy/local/env/grafana.env` |
| <http://localhost:8090/admin/> | Keycloak console: the administrator of `deploy/local/env/keycloak.env` |
| <http://localhost:8025> | Every e-mail the stack sent |

A browser warns about the certificate: the authority of the proxy is unknown to it. With `curl`,
give that authority instead of turning the check off:

```sh
deploy/local/stack.sh exec -T proxy cat /data/caddy/pki/authorities/local/root.crt > /tmp/plantaludum-local-ca.crt
curl --cacert /tmp/plantaludum-local-ca.crt -i https://api.localhost/api/v1/status
```

## Rehearse the first deployment

Follow [First deployment](../../docs/deployment/first-deployment.md) with these replacements.
Where the page says `deploy/stack.sh`, type `deploy/local/stack.sh`.

| Step | Local variant |
| --- | --- |
| 1. The machine | Your computer, with the requirements above |
| 2. DNS | Nothing: `*.localhost` names resolve to your computer |
| 3. The backup storage | Nothing: `init-env.sh` sets a local folder |
| 4. The configuration files | `deploy/local/init-env.sh` |
| 5. The images | `deploy/local/stack.sh build api keycloak`, as above |
| 6. First start | The same, with <https://api.localhost> |
| 7. Realm settings | The same. No SSH tunnel: <http://localhost:8090/admin/>. The secrets go to `deploy/local/env/api.env` |
| 8. Mail | No DNS record and no open port: read the messages at <http://localhost:8025>. Each one carries a `DKIM-Signature` header |
| 9. Load the data | Put the files in `deploy/local/data`, or set `DATA_DIR` in `deploy/local/env/stack.env` to their folder |
| 10. Backups | The same, without the systemd timer. The restore test: `STACK=deploy/local/stack.sh deploy/backup/restore-test.sh` |
| 11. Final checks | `deploy/local/smoke-test.sh`, without arguments |

To check an alert: `deploy/local/stack.sh stop api`, wait eight minutes for the e-mail
`[FIRING:1] API not reporting` at <http://localhost:8025>, then `deploy/local/stack.sh up -d`.

## Rehearse a deployment

[`deploy/deploy.sh`](../deploy.sh) is the script a promotion runs on the production machine
([Deploy and roll back](../../docs/deployment/deploy-and-rollback.md)). It pulls its images, so
the rehearsal needs a registry on your computer, and images named by a commit.

1. Start a registry, and name the images of `stack.env` after it. The script keeps the name of
   each image and replaces its tag by the commit it deploys:

   ```sh
   docker run -d --name plantaludum-registry -p 127.0.0.1:5001:5000 registry:2
   sed -i.bak -e 's|^API_IMAGE=.*|API_IMAGE=localhost:5001/plantaludum/api:none|' \
     -e 's|^KEYCLOAK_IMAGE=.*|KEYCLOAK_IMAGE=localhost:5001/plantaludum/keycloak:none|' \
     deploy/local/env/stack.env
   ```

2. Build and push the two images of the commit to deploy:

   ```sh
   commit=$(git rev-parse HEAD)
   docker build --secret id=github_token,env=GITHUB_TOKEN \
     --build-arg VERSION="${commit::7}" --build-arg COMMIT="$commit" \
     --tag "localhost:5001/plantaludum/api:$commit" .
   docker build --secret id=github_token,env=GITHUB_TOKEN \
     --tag "localhost:5001/plantaludum/keycloak:$commit" deploy/keycloak
   docker push "localhost:5001/plantaludum/api:$commit"
   docker push "localhost:5001/plantaludum/keycloak:$commit"
   ```

3. Deploy it, with the configuration of the local variant and a log file of your own:

   ```sh
   export PLANTALUDUM_ENV_DIR="$PWD/deploy/local/env"
   export PLANTALUDUM_COMPOSE_FILES="$PWD/deploy/local/compose.override.yaml"
   export PLANTALUDUM_DEPLOY_LOG="$PWD/deploy/local/env/deployments.log"
   deploy/deploy.sh deploy "$commit"
   ```

   It ends with `Done: <commit> is in service.` and the status 0.

The script only compares the commit with the tag of the images and with what the API announces,
so any 40 hexadecimal characters stand for a commit here. To rehearse the other cases, build
other images under other tags:

| Case | How | Expected |
| --- | --- | --- |
| Go back | `deploy/deploy.sh rollback <previous commit> 0 after-api` | Status 0, the API announces the previous commit |
| Go back with the schema | Deploy an image whose changelog has one more change set, then `rollback <previous commit> 1 after-api`, and again with `before-api` | A `rolled_back` line for the change set, in the order asked for |
| Missing image | `deploy/deploy.sh deploy` with a commit that was never pushed | Status 1 at "pull the images". `stack.env` and the containers are unchanged |
| Failing migration | Deploy an image whose changelog has a change set that fails | Status 1 at "apply the pending schema migrations". The API container is the same as before |
| API that does not reach the state | Push the image of one commit under the tag of another, and deploy that tag with `PLANTALUDUM_DEPLOY_TIMEOUT=40` | Status 1 at "wait for the API", with the state of the services and the log of the API |

Remove the registry at the end: `docker rm -f plantaludum-registry`.

## Stop and remove

```sh
deploy/local/stack.sh down                       # stop, keep the data
deploy/local/stack.sh --profile backup --profile tools down --volumes   # stop and remove the data
rm -rf deploy/local/env                          # forget the configuration and the local backups
```

If you remove `deploy/local/env`, remove the volumes too: PostgreSQL writes the passwords of that
folder in its volume at its first start, and a new folder has other passwords.

On Docker Desktop, the "Disk usage" panel of Grafana shows the disk of the virtual machine of
Docker, not the one of your computer.
