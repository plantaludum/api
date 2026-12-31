from __future__ import annotations

import subprocess
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from .errors import RepositoryError

DEFAULT_REPOSITORY = "https://gitlab.inria.fr/botascopia/model.git"
SCHEME_DIRECTORY = "schemes/common"


@dataclass(frozen=True)
class Snapshot:
    """One commit of the scheme repository, read without checking it out."""

    clone: Path
    repository: str
    ref: str
    commit: str
    committed_at: str

    def scheme_files(self) -> list[tuple[str, str]]:
        """The name and the content of each `.scheme` file of the scheme directory, by name."""
        listing = _git(self.clone, "ls-tree", "--name-only", self.commit, f"{SCHEME_DIRECTORY}/")
        paths = sorted(path for path in listing.splitlines() if path.endswith(".scheme"))
        if not paths:
            raise RepositoryError(f"commit {self.commit} has no .scheme file in {SCHEME_DIRECTORY}")
        return [(Path(path).name, _git(self.clone, "show", f"{self.commit}:{path}")) for path in paths]


def open_snapshot(repository: str, ref: str, cache: Path) -> Snapshot:
    """Resolves `ref` in a local clone, or in the clone of `repository` kept in `cache`."""
    local = Path(repository).expanduser()
    if local.is_dir():
        # A local clone is read as it is, so that the run needs no network access.
        clone = local
        candidates = [f"refs/heads/{ref}", f"refs/remotes/origin/{ref}", f"refs/tags/{ref}", ref]
        origin = _git_or_none(clone, "config", "--get", "remote.origin.url")
        address = origin or str(local.resolve())
    else:
        clone = _fetched(repository, cache)
        # The local branches of the cache are never moved by a fetch, so they come last.
        candidates = [f"refs/remotes/origin/{ref}", f"refs/tags/{ref}", ref]
        address = repository

    commit = next(
        (
            resolved
            for candidate in candidates
            if (resolved := _git_or_none(clone, "rev-parse", "--verify", "--quiet", f"{candidate}^{{commit}}"))
        ),
        None,
    )
    if commit is None:
        raise RepositoryError(f"reference '{ref}' not found in {address}")
    return Snapshot(clone, address, ref, commit, _commit_date(clone, commit))


def _fetched(repository: str, cache: Path) -> Path:
    if (cache / ".git").exists():
        _git(cache, "remote", "set-url", "origin", repository)
        _git(cache, "fetch", "--quiet", "--prune", "--tags", "origin")
    else:
        cache.parent.mkdir(parents=True, exist_ok=True)
        _run(["git", "clone", "--quiet", "--no-checkout", repository, str(cache)])
    return cache


def _commit_date(clone: Path, commit: str) -> str:
    written = _git(clone, "show", "--no-patch", "--format=%cI", commit).strip()
    in_utc = datetime.fromisoformat(written).astimezone(timezone.utc)
    return in_utc.strftime("%Y-%m-%dT%H:%M:%SZ")


def _git(clone: Path, *arguments: str) -> str:
    return _run(["git", "-C", str(clone), *arguments])


def _git_or_none(clone: Path, *arguments: str) -> str | None:
    try:
        return _git(clone, *arguments).strip() or None
    except RepositoryError:
        return None


def _run(command: list[str]) -> str:
    try:
        completed = subprocess.run(command, capture_output=True, check=False)
    except FileNotFoundError as error:
        raise RepositoryError("git is not installed") from error
    if completed.returncode != 0:
        detail = completed.stderr.decode("utf-8", errors="replace").strip()
        raise RepositoryError(f"{' '.join(command)} failed: {detail}")
    try:
        return completed.stdout.decode("utf-8")
    except UnicodeDecodeError as error:
        raise RepositoryError(f"the output of {' '.join(command)} is not UTF-8") from error
