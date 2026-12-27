# Branches and promotion

The repository has two long-lived branches. Work is integrated on one, and production runs the
other. Moving the second one to the first is a promotion, and a promotion deploys. Only a
[release](releases.md) is promoted, so every deployment has a version.

| Branch | Role | What a push does |
| --- | --- | --- |
| `staging` | Integration: it receives the finished work. It is the default branch | Runs the [checks](continuous-integration.md) and publishes the two images of the commit. Production does not change |
| `main` | Production: it holds what runs | [Deploys](deploy-and-rollback.md) the commit to the production machine and [publishes](releases.md#what-the-publication-does) its version |

`main` is always an ancestor of `staging`: it points to a commit of `staging`, the same or an
older one.

```
            main                 staging
              │                     │
  A ── B ── C ── D ── E ── F ── G ──┘
```

Here production runs `C`, a release commit. `D` to `G` are integrated and wait for a release
and its promotion.

## How work arrives on `staging`

- **An OpenSpec change**: its feature branch starts from `origin/staging`, and archiving the
  change rebases it on `origin/staging` and pushes it there. Nothing is pushed to `main`.
- **A direct push** of a maintainer, for a small fix.
- **A pull request**, which targets `staging` because it is the default branch.

Before a push, check the commit messages against `staging`:

```sh
git fetch origin staging
scripts/check-commits.sh
```

## Promote

A promotion takes two commands: one prepares the release on `staging`, the other promotes it
once its checks are green.

To see what a promotion would put into production:

```sh
git fetch origin
git log --oneline origin/main..origin/staging
```

To prepare the release, on the latest commit of `staging` ([Releases](releases.md#prepare-a-release)):

```sh
scripts/release.sh
```

It pushes one release commit to `staging`, which holds the new version and the changelog. To
promote it, from any clone of the repository:

```sh
scripts/promote.sh
```

To promote an older release commit of `staging`:

```sh
scripts/promote.sh <commit>
```

The script fetches `staging`, `main` and the version tags. It refuses a commit that is not on
`origin/staging` or that does not descend from `origin/main`, and a commit that is not a
release commit. It then lists the commits it promotes and pushes the commit to `main`. That
push starts the deployment and the publication of the version: follow them in the *Deploy*
workflow ([Deploy and roll back](deploy-and-rollback.md#follow-a-deployment)) and in the
*Release* workflow ([Releases](releases.md#what-the-publication-does)).

When the commit is not a release, the script changes nothing and names the command to run:

```
promote: <commit> is not a release commit: prepare a release first with scripts/release.sh (docs/deployment/releases.md)
```

It refuses in the same way a release commit whose version already has a tag on another commit:
that version was published, so prepare a new one.

| Exit code | Meaning |
| --- | --- |
| 0 | `main` moved, or was already at the commit |
| 1 | The commit was refused, by the script or by GitHub. `main` did not move |
| 2 | The script could not run: unknown commit, no access to `origin`, a local version tag that differs from the one of `origin` |

A promotion creates no commit. `main` moves forward to a commit that already exists, so the
commit in production has the identifier of a commit that was verified on `staging`, and its
images are the ones that were built there. This is why `main` is never the target of a pull
request: GitHub would merge it with a merge commit, a squash or a rebase, and each one writes a
commit that has no image and that no check ever ran on.

### Which commits can be promoted

A commit can be promoted when it is a release commit and its four required checks are green:
`commits`, `build`, `deployment` and `publish`.

A release commit is written by `scripts/release.sh`: its subject is `chore(release): vX.Y.Z`
and its `VERSION` file holds `X.Y.Z`. The promotion script checks it. The ruleset of `main`
does not: a maintainer who pushes a verified commit to `main` with plain git deploys it without
a version, and the *Release* workflow then publishes nothing.

GitHub runs the checks on the last commit of each push only. `scripts/release.sh` pushes the
release commit alone, so a release commit always has its checks.

To see the checks of the last commit of `staging`:

```sh
gh api "repos/plantaludum/api/commits/$(git rev-parse origin/staging)/check-runs" \
  --jq '.check_runs[] | "\(.name)  \(.conclusion // .status)"'
```

When GitHub refuses a promotion, its message names the missing check:

- **A check is still running**: wait for it, then promote again.
- **A check failed**: fix it on `staging` with a new commit, prepare the release again, and
  promote the new release commit.
- **No check ran on the commit**: it was in the middle of a push. Prepare the release again.

The checks do not run again on `main`: the promoted commit keeps the result of its push to
`staging`.

## Settings on GitHub

These settings are made by hand, once, in the settings of the repository.

### Default branch

*Settings* → *General* → *Default branch*: `staging`. A new clone and a new pull request then
start from the branch where work lands.

### Ruleset of `main`

*Settings* → *Rules* → *Rulesets* → *New branch ruleset*:

| Setting | Value |
| --- | --- |
| Enforcement status | Active |
| Bypass list | Empty. No role and no person bypasses the rules, administrators included |
| Target branches | `main` |
| Restrict deletions | On |
| Require linear history | On |
| Require status checks to pass | On, with the checks `commits`, `build`, `deployment` and `publish` |
| Require branches to be up to date before merging | Off |
| Block force pushes | On |
| Require a pull request before merging | **Off**. A promotion is a direct push |

The four names are job names: `commits`, `build` and `deployment` in
[`ci.yml`](../../.github/workflows/ci.yml), `publish` in
[`images.yml`](../../.github/workflows/images.yml). If a job is renamed, the ruleset requires a
check that never reports and refuses every promotion: change the name in the ruleset too.

Requiring `publish` guarantees that a promoted commit has its two images.

### Ruleset of `staging`

A second ruleset, with the target branch `staging`, the same empty bypass list, and two rules
only: *Restrict deletions* and *Block force pushes*. The history of `staging` is then never
rewritten, so `main` stays one of its ancestors and a promotion stays a fast-forward.

### Check the rules

A push to `main` of a commit without checks must be refused. From a clone, with a commit that
exists nowhere else:

```sh
git fetch origin main
git push origin "$(git commit-tree -p origin/main -m 'test: refused push' 'origin/main^{tree}')":refs/heads/main
```

GitHub answers `push declined due to repository rule violations` and names the required checks.
The commit was never on a branch, so nothing has to be cleaned up.

The key that deploys is not part of these settings: it belongs to the `production` environment
([Configuration](configuration.md#automatic-deployments)). The version tags have their own
ruleset ([Releases](releases.md#ruleset-of-the-version-tags)).

## The other repositories

Only this repository has a `staging` branch, because only it is deployed by a promotion. The
other repositories of the project keep `main` as their only long-lived branch.
