# Releases

The API and its Kotlin SDK share one version, written `X.Y.Z`. A version is prepared on
`staging` by one command, and published when its commit is
[promoted](branching.md#promote) to `main`. Nothing is edited by hand: the version and the
[changelog](../../CHANGELOG.md) are computed from the commit messages.

| Step | Who | What happens |
| --- | --- | --- |
| Prepare | A maintainer, with `scripts/release.sh` | One release commit on `staging` updates `CHANGELOG.md` and `VERSION` |
| Verify | GitHub | The four checks run on the release commit, and its images are published, like for any commit of `staging` |
| Promote | A maintainer, with `scripts/promote.sh` | `main` moves to the release commit, which deploys it |
| Publish | GitHub, the *Release* workflow | The tag `vX.Y.Z`, the GitHub Release, the version tag of the API image and the SDK `X.Y.Z` |

One release gives the same version to the tag, the GitHub Release, the image, the SDK package
and the [information route](deploy-and-rollback.md#follow-a-deployment) of production.

## Prepare a release

Run the command on the latest commit of `staging`, with a clean working tree. It needs Docker.

To see the version and the section of the changelog that a release would write:

```sh
git fetch origin && git switch --detach origin/staging
scripts/release.sh --dry-run
```

The preview writes no file, creates no commit and pushes nothing. To prepare the release:

```sh
scripts/release.sh
```

The command:

1. fetches `staging` and the version tags;
2. computes the next version from the commits added since the last version tag;
3. generates the whole `CHANGELOG.md` and writes the version in `VERSION`;
4. commits both files as `chore(release): vX.Y.Z` and pushes that commit to `staging`.

It never pushes to `main` and never creates a tag.

It refuses to run, and changes nothing, in these cases:

| Message | What to do |
| --- | --- |
| `the working tree holds uncommitted changes` | Commit or stash the changes |
| `HEAD ... is not the latest commit of staging` | `git fetch origin && git switch --detach origin/staging` |
| `nothing to release: no commit was added since vX.Y.Z` | There is no change to release |
| `nothing to release: HEAD is already the release commit of X.Y.Z` | The release is prepared: promote it |
| `the starting tag is missing` | Push the [starting tag](#the-starting-tag) |
| `the push to staging was refused` | Someone pushed in the meantime: run the command again |

| Exit code | Meaning |
| --- | --- |
| 0 | The release commit is on `staging`, or the preview was printed |
| 1 | The release was refused. Nothing changed |
| 2 | The command could not run: no access to `origin`, Docker not available |

Then wait for the four checks of the release commit, and promote it:

```sh
scripts/promote.sh
```

`scripts/promote.sh` promotes a release commit only
([Branches and promotion](branching.md#which-commits-can-be-promoted)).

### A release that was not promoted

A release commit that stays on `staging` publishes nothing. When more commits follow it, run
`scripts/release.sh` again and promote the new release commit. The command computes from the
last version tag again, so the new section replaces the one that was never published. The
version is the same one, or a higher one if the new commits ask for it.

### An urgent fix

There is no shortcut: push the fix to `staging`, run `scripts/release.sh`, wait for the checks
and run `scripts/promote.sh`. The fix reaches production under a new version.

## How the version is computed

The next version comes from the commits added since the last version tag. The maintainer does
not choose it.

| The commits hold | The version becomes | Example after `0.22.0` |
| --- | --- | --- |
| A breaking change, from `1.0.0` on | Next major version | `2.0.0` after `1.4.0` |
| A breaking change, while the version is `0.x` | Next minor version | `0.23.0` |
| Otherwise, a `feat` commit | Next minor version | `0.23.0` |
| Otherwise, anything else | Next patch version | `0.22.1` |

A breaking change is a commit with `!` before the colon of its subject, or with a
`BREAKING CHANGE:` footer in its body. A release that holds only `docs`, `build` or `ci`
commits still gets a new patch version, because every deployment has a version.

From `1.0.0` on, a major version tells that the contract of the API changed in a way that
breaks a client of the previous version. While the version is `0.x`, no commit raises the major
number: a breaking change raises the minor number, and its section of the changelog still
lists it under **Breaking Changes**. `1.0.0` is not computed: it needs a decision of its own.

`VERSION`, at the root of the repository, holds the last prepared version. A release commit is
a commit whose subject is `chore(release): vX.Y.Z` and whose `VERSION` file holds `X.Y.Z`.
`scripts/version.sh` gives the version that a commit announces:

| Commit | `scripts/version.sh` | Read as |
| --- | --- | --- |
| A release commit | `0.22.0` | The release `0.22.0` |
| Any other commit | `0.22.0+4f2a91c` | A build made after `0.22.0`, from the commit `4f2a91c` |

The API image of a commit is built with that value, and the API returns it in `build.version`
on `/actuator/info`. A version without `+` is therefore always a release.

## Write a commit for the changelog

The changelog is made of commit subjects, so a subject is written for the person who uses the
API, not for the person who reads the code. The [commit rule](continuous-integration.md#the-commit-rule)
gives the form. This table says what becomes of each type:

| Type | In the changelog |
| --- | --- |
| `feat` | Under **Features** |
| `fix` | Under **Bug Fixes** |
| `perf` | Under **Performance Improvements** |
| `revert` | Under **Reverts** |
| `docs`, `test`, `chore`, `refactor`, `build`, `ci`, `style` | Not listed, unless the commit is a breaking change |
| Any type with `!` or a `BREAKING CHANGE:` footer | Under **Breaking Changes**, and nowhere else |

The scope is printed in bold before the description. The description is printed as written:
start it with a verb, in lowercase, without a final period.

| Subject | Entry |
| --- | --- |
| `feat(quiz): rename a quiz` | **Features**: `- **quiz:** rename a quiz` |
| `fix: answer 404 on an unknown quiz` | **Bug Fixes**: `- answer 404 on an unknown quiz` |
| `perf(taxon): search the names with an index` | **Performance Improvements**: `- **taxon:** search the names with an index` |
| `refactor(feed): split the query` | Nothing |
| `refactor(quiz)!: drop the legacy quiz type` | **Breaking Changes**: `- **quiz:** drop the legacy quiz type` |

For a breaking change, say in a `BREAKING CHANGE:` footer what a client must do. The text of
the footer follows the entry:

```
feat(api)!: remove the legacy feed route

BREAKING CHANGE: use GET /api/v1/feed
```

```markdown
### Breaking Changes

- **api:** remove the legacy feed route

  use GET /api/v1/feed
```

The body of a commit, the issue references and the name of the author do not appear. A wrong
subject on `staging` cannot be rewritten: the next release lists it as it is.

## The changelog

[`CHANGELOG.md`](../../CHANGELOG.md) has one section per version, the latest first, with the
version and a date. The date is the date of the newest commit of the release, in UTC, not the
day the release was prepared: the same history always gives the same file.

[git-cliff](https://git-cliff.org) generates it from [`cliff.toml`](../../cliff.toml).
`scripts/git-cliff.sh` runs one pinned version of git-cliff on every machine: the `git-cliff`
of the `PATH` when it has that version, otherwise a container image pinned by digest. To
generate the changelog without writing it:

```sh
scripts/git-cliff.sh
```

Never edit `CHANGELOG.md` or `VERSION` by hand. The `commits` check runs
[`scripts/check-changelog.sh`](continuous-integration.md#the-changelog-check) on each push: it
rejects a commit that changes one of the two files and is not a release commit, and a release
commit whose changelog is not the generated one. A rejected commit cannot be promoted.

To change the wording of the header or the layout of the sections, change `cliff.toml`. The
next release regenerates the whole file, the sections of the past versions included.

### Earlier versions of the SDK

Before `0.22.0`, the SDK had its own versions, its own tags `sdk-vX.Y.Z` and a changelog
written by hand. [`sdk/CHANGELOG.md`](../../sdk/CHANGELOG.md) keeps these versions, up to
`0.21.0`, and is not updated any more. The changelog of the repository ends with a link to it.

The old tags stay in the repository. A new `sdk-v*` tag publishes nothing.

## What the publication does

The workflow [`.github/workflows/release.yml`](../../.github/workflows/release.yml) starts on
each push to `main`, next to the [deployment](deploy-and-rollback.md). For a release commit,
its job `release` runs these steps:

| Step | Result |
| --- | --- |
| Read the version | The version of the commit. A commit that is not a release commit ends the job with a notice: nothing is published |
| Refuse a version that is tagged on another commit | A version never moves to another commit |
| Extract the notes of the version | `scripts/release-notes.sh X.Y.Z`: the section of the version in `CHANGELOG.md` |
| Create the tag and the GitHub Release | The tag `vX.Y.Z` on the promoted commit, and a GitHub Release with the notes |
| Add the version tag to the API image | `ghcr.io/plantaludum/api:X.Y.Z` names the image `ghcr.io/plantaludum/api:<commit>`. Nothing is built |

Then its job `sdk` calls [`sdk-publish.yml`](../../.github/workflows/sdk-publish.yml), which
publishes the SDK `X.Y.Z` from the sources of the tag.

The publication does not wait for the deployment, and the deployment does not wait for it. If
the deployment fails, the version exists and names a commit that did not reach service: fix
the problem and release again.

To check a release, `0.22.0` here:

```sh
gh release view v0.22.0
git fetch origin --tags && git rev-parse 'v0.22.0^{commit}'
docker buildx imagetools inspect ghcr.io/plantaludum/api:0.22.0
curl -s https://api.plantaludum.org/actuator/info
```

The digest of the image `0.22.0` is the one of the image of the commit, and the information
route answers `"version":"0.22.0"` with the promoted commit.

### Run the publication again

A step that fails ends the run in error, and the red step names what is missing. Each step
does nothing when its result exists, so the same run can be started again:

```sh
gh run list --workflow release.yml --limit 5
gh run rerun <run id> --failed
```

To publish again the SDK only, for a release whose tag exists:

```sh
gh workflow run sdk-publish.yml -f tag=v0.22.0
```

The workflow publishes from the sources of the tag, whatever the branch it is started from. It
ends in success without publishing when the SDK of that version is already in the registry.

### An SDK published in part

The SDK is five packages: `org.plantaludum.plantaludum-api-kotlin-sdk`, and the same name
followed by `-jvm`, `-iosarm64`, `-iossimulatorarm64` and `-iosx64`. The registry refuses to
write a version twice. If a publication stopped after some of them were written, a new attempt
fails on the first package that exists.

Delete the version `X.Y.Z` of each package that has it: on GitHub, the *Packages* of the
repository, then the package, *Package settings*, *Manage versions*. Then start
`sdk-publish.yml` by hand as above.

## Settings on GitHub

These two settings are made by hand, once.

### The starting tag

The changelog starts after SDK `0.21.0`. The tag `v0.21.0` marks that point: it is on the commit
that SDK `0.21.0` was published from, the commit of the tag `sdk-v0.21.0`. The history before it
is not listed in the changelog, and the first shared version, `0.22.0`, is computed from it.

```sh
git fetch origin --tags
git tag v0.21.0 'sdk-v0.21.0^{commit}'
git push origin v0.21.0
```

Pushing this tag starts no workflow and publishes nothing. If `git tag` opens an editor, the
configuration signs tags: create it with `git -c tag.gpgSign=false tag ...`.

### Ruleset of the version tags

*Settings* → *Rules* → *Rulesets* → *New tag ruleset*:

| Setting | Value |
| --- | --- |
| Enforcement status | Active |
| Bypass list | Empty |
| Target tags | `v*` |
| Restrict creations | **Off**. The *Release* workflow creates the tag |
| Restrict updates | On |
| Restrict deletions | On |

A version tag then never moves to another commit and is never removed.

## Change the release scripts

Each script has its tests, which the `commits` check runs. They need Docker, and they create
their repositories in a temporary directory:

| Script | Tests |
| --- | --- |
| `scripts/version.sh` | `scripts/version-test.sh` |
| `scripts/git-cliff.sh` | `scripts/git-cliff-test.sh` |
| `cliff.toml` | `scripts/changelog-test.sh` |
| `scripts/release.sh` | `scripts/release-test.sh` |
| `scripts/check-changelog.sh` | `scripts/check-changelog-test.sh` |
| `scripts/release-notes.sh` | `scripts/release-notes-test.sh` |
| `scripts/promote.sh` | `scripts/promote-test.sh` |

To change the version of git-cliff, change the version and the digest together in
`scripts/git-cliff.sh`, then run `scripts/changelog-test.sh`. A new version can print the past
sections in another way: the next release then rewrites them, and its diff shows it.
