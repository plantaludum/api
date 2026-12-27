# Avatar generator

The API gives every account an avatar in the Plantaludum style. It does not draw the avatar
itself: it runs `plantaludum-avatar`, a command-line program written in Rust on the official
DiceBear library (`dicebear-core`). DiceBear has no library for Kotlin or Java. Every official
DiceBear library gives the same SVG, byte for byte, for the same seed and the same style, so the
program draws exactly what DiceBear Studio and the DiceBear CLI preview.

The program changes one thing in the DiceBear output: it writes every `href` reference as
`xlink:href` and declares the `xlink` namespace on the root element. DiceBear draws each component
with `<use href="#id">`, and some SVG renderers, Skia among them, only follow `xlink:href`: they
would draw the background alone. Browsers follow both forms.

The program lives in `avatar-generator/`:

| Path | Content |
| --- | --- |
| `Cargo.toml` | The crate. Its `version` is the version of the style |
| `Cargo.lock` | Committed, so that a build always uses the same DiceBear version |
| `style/plantaludum-avatar-style.json` | The DiceBear definition of the style, embedded in the binary at compile time |
| `src/main.rs` | The two commands |
| `tests/` | The checks, with one SVG made by the DiceBear CLI as a reference |
| `build.sh` | Release build |

## Build

The build needs a Rust toolchain, version 1.88 or later (<https://rustup.rs>). Maven does not run
Cargo: build the program yourself, once, and again after each change of the style.

```
./avatar-generator/build.sh
```

The script builds the release binary and prints its path:
`avatar-generator/target/release/plantaludum-avatar`. The binary runs only on the platform that
built it.

To run the checks of the program:

```
cd avatar-generator && cargo test
```

## Commands

```
plantaludum-avatar generate --seed=<seed>
```

Writes the SVG of the avatar of this seed to the standard output and exits with 0. The same seed
always gives the same SVG. The seed and its option are one argument, so a seed that starts with
`-` is accepted. The SVG has no fixed size: it scales to its container.

```
plantaludum-avatar style-version
```

Writes the version of the embedded style, such as `0.1.0`, and exits with 0.

Any failure writes a message to the standard error and exits with a non-zero status.

## Configuration of the API

| Property | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `plantaludum.user.avatar.enabled` | | `true` | Avatar generation on or off |
| `plantaludum.user.avatar.generator-path` | `AVATAR_GENERATOR_PATH` | empty | Path of the binary |
| `plantaludum.user.avatar.timeout` | | `PT5S` | Maximum duration of one run |
| `plantaludum.user.avatar.max-concurrent` | | `4` | Runs allowed at the same time |

For a local run, set the path printed by `build.sh` in `.env`:

```
AVATAR_GENERATOR_PATH=/absolute/path/to/api/avatar-generator/target/release/plantaludum-avatar
```

With `enabled` true, the API runs `style-version` when it starts. It refuses to start when the
path is blank, when the file is missing or cannot be executed, or when the program does not
answer. The error names `plantaludum.user.avatar.generator-path`.

With `enabled` false, the API starts without the binary and runs nothing. It still serves the
avatars already stored, and an account without an avatar has a null `avatarUrl`. The command-line
tools (`./seed`, `./ingest`, `./enrich`) run with `enabled` false.

## What a deployment must provide

The API image provides the first two points: its build compiles the generator for the platform of
the image, copies it to `/app/plantaludum-avatar` and sets `AVATAR_GENERATOR_PATH` to that path
(`Dockerfile`). A deployment made from the image, such as the
[production stack](deployment/architecture.md), has nothing to install.

A deployment that runs the jar without the image must provide them itself:

- The binary, built for the platform of the deployment, placed next to the application. It is not
  inside the jar: a file inside a jar cannot be executed.
- `AVATAR_GENERATOR_PATH`, the path of that binary, readable and executable by the user that runs
  the API.

In both cases the migration of the table `user_avatar` must be applied before the API starts. The
production stack applies the migrations at each start.

No other container and no network access are needed: the API starts the program as a child
process, once per account without an avatar.

## Change the style

1. Replace `avatar-generator/style/plantaludum-avatar-style.json` with the new export of DiceBear
   Studio.
2. Bump `version` in `avatar-generator/Cargo.toml`. The API stores this version with every avatar
   it generates.
3. Make the reference SVG again with the DiceBear CLI (`npm install -g dicebear`), with the seed
   written in `tests/cli.rs`. Keep the file as the CLI writes it: the test applies the `xlink:href`
   rewrite itself before it compares.

   ```
   cd avatar-generator
   dicebear create ./style/plantaludum-avatar-style.json --seed <seed> -o tests/fixtures/reference.svg
   ```

4. Run `cargo test`, then `./build.sh`.
5. Check that the new style still renders on a Skia renderer, for example with the iOS simulator:
   a style that uses an SVG feature Skia does not draw would show a partial avatar.

An avatar already stored never changes: only the accounts without an avatar get the new style. An
upgrade of `dicebear-core` can change the rendering, so treat it as a change of the style and bump
the version.
