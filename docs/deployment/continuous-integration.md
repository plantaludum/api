# Continuous integration

The workflow [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) verifies every commit
pushed to a branch of the repository, and every pull request opened from a fork. A pull request
opened from a branch of the repository shows the checks of the push of its last commit.

It reports after the push: it does not prevent a commit from reaching a branch.

## The two checks

| Check | What it verifies |
| --- | --- |
| `commits` | The messages of the new commits follow the [commit rule](#the-commit-rule). It first runs `shellcheck` on the scripts of the rule, and their tests |
| `build` | The avatar generator builds and passes its tests, then the whole API compiles and passes every test with `mvn test`, [Testcontainers](../testcontainers.md) tests included |

`commits` examines only what the push adds:

| Event | Commits examined |
| --- | --- |
| Pull request from a fork | Those of the pull request |
| Push to an existing branch | Those added since the previous push |
| First push of a branch, or push that rewrites its history | Those that `main` does not hold |

A push that rewrites the history of `main` can leave no way to know which commits are new. The
check then fails instead of passing without examining anything.

`build` compiles the avatar generator before the API, because the tests that need this program
skip themselves when it is missing. The job fails if the program is not there, so a green check
means that these tests ran.

On a branch other than `main`, a new push cancels the run of the previous one. On `main`, every
push keeps its own result.

## Read a failure

Open the failing check from the commit or the pull request on GitHub, then the step in red.

- **Check the commit messages**: the log lists each rejected commit with the reason. See
  [Fix a rejected commit](#fix-a-rejected-commit).
- **Build and test the API**: start from the end of the log. Maven names each failing test there,
  under `Failures:` or `Errors:`, or the file that does not compile. Do not search for `ERROR`: the
  tests of failure cases log errors in a green run too. See
  [Reproduce locally](#reproduce-locally).
- **Test the avatar generator**: Cargo lists the failing tests under `failures:`.

A test that fails and then passes without any change is flaky. Run the job again once, and open an
issue for the test if it passes. The workflow never retries by itself, because a retry would hide
the defect.

## Reproduce locally

You need the tools listed in the [README](../../README.md#run-locally), with Docker running. Run
these commands from the root of the repository.

The commit check, on the commits that `origin/main` does not hold:

```sh
git fetch origin main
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

After a change to `scripts/check-commits.sh`, run its tests. Add a case there first when you find a
message that the rule judges wrongly:

```sh
scripts/check-commits-test.sh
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

Twelve commits of `main` predate the rule and break it, the initial commit included. They stay as
they are: the check examines new commits only.

## Fix a rejected commit

The last commit:

```sh
git commit --amend
```

An older commit of your branch: mark it `reword` in the list that opens, or `fixup` to merge a
`fixup!` commit into the one above it.

```sh
git rebase -i origin/main
```

Run `scripts/check-commits.sh` again, then push. If the branch was already pushed, use
`git push --force-with-lease`.

Do not rewrite a commit that is already on `main`. Its check stays red, and the next push is judged
on its own commits.

### Check before each push

Git can run the check for you. This hook is optional, and a clone does not install it. It applies to
every worktree of the clone:

```sh
hook="$(git rev-parse --git-path hooks)/pre-push"
printf '#!/bin/sh\nexec scripts/check-commits.sh\n' > "$hook"
chmod +x "$hook"
```

The command replaces an existing `pre-push` hook.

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
- Reference no secret other than `GITHUB_TOKEN` in this workflow.
- Pass the values of the event to a script through `env:`, never with `${{ }}` inside `run:`. A
  branch name is text chosen by its author, and it would run as code.
- Pin each action to a commit SHA, with its version in a comment.

One setting on GitHub completes the workflow: the Actions settings of the `api` repository require
an approval before they run the workflow of any outside contributor.

On your machine, Maven reads your own token from the server `github-plantaludum` of
`~/.m2/settings.xml`.
