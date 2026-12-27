# Continuous integration

The workflow [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) verifies every commit
pushed to a branch of the repository, and every pull request opened from a fork. A pull request
opened from a branch of the repository shows the checks of the push of its last commit.

It reports after the push: it does not prevent a commit from reaching `staging` or a feature
branch. `main` is different: it accepts only a commit whose checks are green
([Branches and promotion](branching.md)).

A push to `main` runs no check. It is a promotion of a commit of `staging`, which keeps the
result of its push to `staging`, and it starts the
[deployment](deploy-and-rollback.md) instead.

| Workflow | Started by | What it can reach |
| --- | --- | --- |
| [`ci.yml`](../../.github/workflows/ci.yml) | A push to any branch but `main`, a pull request from a fork | Reads the repository and the packages |
| [`images.yml`](../../.github/workflows/images.yml) | A push to `staging`, or by hand | Writes the two images |
| [`deploy.yml`](../../.github/workflows/deploy.yml) | A push to `main` | The production machine, with the deployment key |
| [`rollback.yml`](../../.github/workflows/rollback.yml) | By hand, from `main` | The production machine, with the deployment key |
| [`sdk-publish.yml`](../../.github/workflows/sdk-publish.yml) | By hand, or an `sdk-v*` tag | Writes the Kotlin SDK package |

## The three checks

| Check | What it verifies |
| --- | --- |
| `commits` | The messages of the new commits follow the [commit rule](#the-commit-rule). It first runs `shellcheck` on the scripts of the rule and of the [promotion](branching.md#promote), and their tests |
| `build` | The avatar generator builds and passes its tests, then the whole API compiles and passes every test with `mvn test`, [Testcontainers](../testcontainers.md) tests included |
| `deployment` | The history holds no secret, the files of the [production stack](architecture.md) are valid, and the API image builds and runs a command. Nothing is pushed |

`commits` examines only what the push adds:

| Event | Commits examined |
| --- | --- |
| Pull request from a fork | Those of the pull request |
| Push to an existing branch | Those added since the previous push |
| First push of a branch, or push that rewrites its history | Those that `staging` does not hold |

A push that rewrites the history of `staging` can leave no way to know which commits are new.
The check then fails instead of passing without examining anything.

`build` compiles the avatar generator before the API, because the tests that need this program
skip themselves when it is missing. The job fails if the program is not there, so a green check
means that these tests ran.

`deployment` runs four steps:

| Step | What it verifies |
| --- | --- |
| Scan the history for secrets | [gitleaks](https://github.com/gitleaks/gitleaks) reports nothing on any commit. The images are public and built from this history |
| Validate the files of the production stack | [`deploy/check.sh`](../../deploy/check.sh): `shellcheck` on the scripts of `deploy/`, the tests of the [entry script](deploy-and-rollback.md#the-entry-script) of the deployment key, `docker compose config` on the Compose file with the example files filled in (and its refusal of the examples left empty), `caddy validate` on the Caddyfile, `promtool check config` on the Prometheus configuration, and the configuration of Loki and of the collector |
| Build the API image | The `Dockerfile` builds. The image is not pushed |
| Run a command of the image | The image starts: `migrate --help` |

A broken Dockerfile or Compose file is therefore caught on the push that breaks it, not on the day
of a deployment.

On a branch other than `staging`, a new push cancels the run of the previous one. On `staging`,
every push keeps its own result, because a commit is promoted on its own checks.

## Read a failure

Open the failing check from the commit or the pull request on GitHub, then the step in red.

- **Check the commit messages**: the log lists each rejected commit with the reason. See
  [Fix a rejected commit](#fix-a-rejected-commit).
- **Build and test the API**: start from the end of the log. Maven names each failing test there,
  under `Failures:` or `Errors:`, or the file that does not compile. Do not search for `ERROR`: the
  tests of failure cases log errors in a green run too. See
  [Reproduce locally](#reproduce-locally).
- **Test the avatar generator**: Cargo lists the failing tests under `failures:`.
- **Validate the files of the production stack**: the log lists each check with `ok` or `FAILED`,
  and the output of the tool under a failed one.
- **Scan the history for secrets**: the log names the file, the line and the commit of each
  finding, with the value hidden. See [A finding of the secret scan](#a-finding-of-the-secret-scan).

A test that fails and then passes without any change is flaky. Run the job again once, and open an
issue for the test if it passes. The workflow never retries by itself, because a retry would hide
the defect.

## Reproduce locally

You need the tools listed in the [README](../../README.md#run-locally), with Docker running. Run
these commands from the root of the repository.

The commit check, on the commits that `origin/staging` does not hold:

```sh
git fetch origin staging
scripts/check-commits.sh
```

It also accepts a range, such as `scripts/check-commits.sh HEAD~3..HEAD`. It exits with 0 when
every commit conforms, 1 when it rejects at least one, and 2 when it could not run.

The avatar generator, then the whole API, in the order of the workflow:

```sh
(cd avatar-generator && cargo test --locked)
export AVATAR_GENERATOR_PATH="$(./avatar-generator/build.sh)"
mvn test
```

One module with the modules it depends on, then one test class:

```sh
mvn -pl user -am test
mvn -pl user -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest=ProcessAvatarGeneratorTest test
```

The checks of the production stack need Docker only:

```sh
deploy/check.sh
```

The API image, as the workflow builds it. The token is the one of your `~/.m2/settings.xml`:

```sh
export GITHUB_TOKEN=<token that reads packages>
docker build --secret id=github_token,env=GITHUB_TOKEN \
  --build-arg VERSION="$(git rev-parse --short HEAD)" --build-arg COMMIT="$(git rev-parse HEAD)" \
  --tag plantaludum-api:ci .
docker run --rm plantaludum-api:ci migrate --help
```

The secret scan of the history:

```sh
docker run --rm --volume "$PWD:/repo:ro" zricethezav/gitleaks:v8.30.1 \
  git /repo --config /repo/.gitleaks.toml --no-banner --redact
```

In a worktree, Git keeps the history outside the folder and the container does not see it: run
the scan from the main clone.

To go further than the checks and start the whole stack on your machine, use the
[local variant](../../deploy/local/README.md).

After a change to `scripts/check-commits.sh`, run its tests. Add a case there first when you find a
message that the rule judges wrongly:

```sh
scripts/check-commits-test.sh
```

After a change to `scripts/promote.sh` or to `deploy/remote/entry.sh`, run theirs:

```sh
scripts/promote-test.sh
deploy/remote/entry-test.sh
```

## The commit rule

A commit message follows the
[conventional commits](https://www.conventionalcommits.org/en/v1.0.0/):

```
<type>(<scope>)!: <description>

<body>
```

- `<type>` is one of `feat`, `fix`, `docs`, `test`, `chore`, `refactor`, `perf`, `build`, `ci`,
  `style` and `revert`.
- `(<scope>)` is optional. It holds lowercase letters, digits and hyphens: a module such as `quiz`
  or `user-api`, or `api`, `sdk`, `ci`.
- `!` is optional. It marks a breaking change.
- Exactly one space follows the colon, and the subject does not end with a space.
- The subject holds no Linear issue identifier. Put it in the body, on a line such as
  `Refs: PLANT-123`.
- An empty line separates the subject from the body.

| Accepted | |
| --- | --- |
| `feat(quiz): rename a quiz` | |
| `feat(api)!: remove the legacy feed route` | Breaking change |
| `revert: rename a quiz` | Revert, with the subject of the reverted commit |

| Rejected | Why |
| --- | --- |
| `Rename a quiz` | No type |
| `feature: rename a quiz` | Unknown type |
| `feat(Quiz): rename a quiz` | Uppercase letter in the scope |
| `feat(quiz,feed): rename a quiz` | Two scopes |
| `feat(quiz): rename a quiz (PLANT-123)` | Issue identifier in the subject |
| `Revert "feat(quiz): rename a quiz"` | Subject written by `git revert`: rewrite it |
| `fixup! feat(quiz): rename a quiz` | Commit to squash before pushing |

Merge commits are not examined.

Twelve commits of the history predate the rule and break it, the initial commit included. They stay as
they are: the check examines new commits only.

## Fix a rejected commit

The last commit:

```sh
git commit --amend
```

An older commit of your branch: mark it `reword` in the list that opens, or `fixup` to merge a
`fixup!` commit into the one above it.

```sh
git rebase -i origin/staging
```

Run `scripts/check-commits.sh` again, then push. If the branch was already pushed, use
`git push --force-with-lease`.

Do not rewrite a commit that is already on `staging` or on `main`: both refuse a rewritten
history. Its check stays red, and the next push is judged on its own commits. The commit itself
cannot be promoted: promote a later one.

### Check before each push

Git can run the check for you. This hook is optional, and a clone does not install it. It applies to
every worktree of the clone:

```sh
hook="$(git rev-parse --git-path hooks)/pre-push"
printf '#!/bin/sh\nexec scripts/check-commits.sh\n' > "$hook"
chmod +x "$hook"
```

The command replaces an existing `pre-push` hook.

## A finding of the secret scan

First decide what the value is.

- **A real secret** (a password, a token, a private key): revoke it where it was issued, now. It
  is public as soon as it was pushed, and removing the commit does not take it back. Then remove
  it from the files.
- **Not a secret**: an identifier of open data, an example. Add the narrowest rule that names it
  to [`.gitleaks.toml`](../../.gitleaks.toml), with a comment that says why. The file already
  accepts the public record keys of GBIF, and only after the names GBIF gives them.

The real configuration of a deployment never enters the repository: `.gitignore` excludes
`deploy/env/*.env` and `deploy/local/env/`, and only the `*.env.example` files, without values,
are committed ([Configuration](configuration.md)).

## Publish the images

The workflow [`.github/workflows/images.yml`](../../.github/workflows/images.yml) builds the API
image and the Keycloak image of one commit and pushes them to the public registry:

| Image | Built from |
| --- | --- |
| `ghcr.io/plantaludum/api:<commit>` | [`Dockerfile`](../../Dockerfile) |
| `ghcr.io/plantaludum/keycloak:<commit>` | [`deploy/keycloak/Dockerfile`](../../deploy/keycloak/Dockerfile) |

`<commit>` is the full hash of the commit. There is no `latest` tag: a deployment names the commit
it runs, and going back is naming a previous one
([Deploy and roll back](deploy-and-rollback.md)). The images are built for `linux/amd64`.

It starts in two ways:

- **Each push to `staging`** publishes the images of its last commit. Its job, `publish`, is one
  of the checks that `main` requires, so a promoted commit always has its two images, and a
  deployment builds nothing.
- **By hand**, for the last commit of another branch: on GitHub, *Actions* → *Images* → *Run
  workflow*, and choose the branch or the tag. With the command line:
  `gh workflow run images.yml --ref <branch>`.

The run scans the history for secrets first, and publishes nothing if it finds one. Its summary
gives the two image names.

The publication does not wait for the other checks. An image of a commit whose tests fail is
harmless: that commit cannot reach `main`, so nothing deploys it.

No pull request starts this workflow, and only a maintainer pushes to `staging`, so the code of
a contributor never runs with the right to write a package. It is the only workflow that can
write the two images. `sdk-publish.yml`, which publishes the Kotlin SDK by hand or on an
`sdk-v*` tag, is the other workflow with the right to write packages.

One setting on GitHub completes it, once, after the first run: in the settings of each of the two
packages of the organization, set the visibility to **public**, so that a machine pulls the
images without an account. Check from any computer that is not signed in to the registry:

```sh
docker logout ghcr.io
docker pull ghcr.io/plantaludum/api:<commit>
docker pull ghcr.io/plantaludum/keycloak:<commit>
```

## Access to GitHub Packages

The build downloads the GBIF client from GitHub Packages, which asks for a token even for a public
Maven package. The workflow uses the token that GitHub creates for each run and that expires with
it. The workflow limits this token to reading the repository and the packages, so there is no secret
to create, store or renew.

The package needs no access grant for the `api` repository. A Maven package on GitHub inherits the
visibility and the permissions of its repository, and `gbif-api-kotlin-sdk` is public.

The code of a pull request from a fork receives nothing more than such a read-only token. Keep it
that way:

- Never use the `pull_request_target` event. It gives the secrets of the repository and a token that
  can write to a run that a fork triggers.
- Never start `images.yml`, `deploy.yml` or `rollback.yml` from a pull request event. The
  deployment key belongs to the `production` environment, which gives it to runs of `main` only
  ([Configuration](configuration.md#automatic-deployments)).
- Reference no secret other than `GITHUB_TOKEN` in this workflow. The `deployment` job passes it
  to the image build as a secret mount, so it is in no layer of the image.
- Pass the values of the event to a script through `env:`, never with `${{ }}` inside `run:`. A
  branch name is text chosen by its author, and it would run as code.
- Pin each action to a commit SHA, with its version in a comment.

One setting on GitHub completes the workflow: the Actions settings of the `api` repository require
an approval before they run the workflow of any outside contributor.

On your machine, Maven reads your own token from the server `github-plantaludum` of
`~/.m2/settings.xml`.
