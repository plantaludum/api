from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path

import pytest

from botascopia_schema.cli import main

from conftest import SCHEME

BROKEN = "plant := {\n  aspect;\n  missing;\n};\n"


class SchemeRepository:
    """A git repository shaped like the Botascopia one, with the test scheme in `schemes/common`."""

    def __init__(self, root: Path) -> None:
        self.root = root
        self.scheme = root / "schemes" / "common"
        self.scheme.mkdir(parents=True)
        self._git("init", "--quiet", "--initial-branch", "main")
        for file in SCHEME.glob("*.scheme"):
            (self.scheme / file.name).write_text(file.read_text(encoding="utf-8"), encoding="utf-8")
        (self.scheme / "README.md").write_text("Not a scheme file.\n", encoding="utf-8")
        self.first_commit = self.commit("test scheme", "2026-01-02T03:04:05+01:00")

    def commit(self, message: str, date: str) -> str:
        self._git("add", "--all")
        self._git("commit", "--quiet", "--message", message, date=date)
        return self._git("rev-parse", "HEAD").strip()

    def write(self, name: str, content: str) -> None:
        (self.scheme / name).write_text(content, encoding="utf-8")

    def _git(self, *arguments: str, date: str | None = None) -> str:
        environment = {
            **os.environ,
            "GIT_AUTHOR_NAME": "Test",
            "GIT_AUTHOR_EMAIL": "test@example.org",
            "GIT_COMMITTER_NAME": "Test",
            "GIT_COMMITTER_EMAIL": "test@example.org",
            # The tests must not depend on the git configuration of the machine.
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_CONFIG_SYSTEM": os.devnull,
        }
        if date is not None:
            environment["GIT_AUTHOR_DATE"] = date
            environment["GIT_COMMITTER_DATE"] = date
        completed = subprocess.run(
            ["git", "-C", str(self.root), *arguments], capture_output=True, check=True, env=environment
        )
        return completed.stdout.decode("utf-8")


@pytest.fixture
def repository(tmp_path: Path) -> SchemeRepository:
    return SchemeRepository(tmp_path / "model")


@pytest.fixture
def working_directory(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    """The directory the script runs from, where it keeps its clone of a remote repository."""
    directory = tmp_path / "api"
    directory.mkdir()
    monkeypatch.chdir(directory)
    return directory


def run(*arguments: str) -> int:
    return main(list(arguments))


def test_schema_of_a_local_clone(repository, tmp_path, capsys):
    out = tmp_path / "out" / "schema.json"

    status = run("--ref", "main", "--out", str(out), "--repo", str(repository.root))

    assert status == 0
    schema = json.loads(out.read_text(encoding="utf-8"))
    assert schema["formatVersion"] == 1
    assert schema["language"] == "fra"
    assert schema["source"] == {
        "repository": str(repository.root.resolve()),
        "ref": "main",
        "commit": repository.first_commit,
        "committedAt": "2026-01-02T02:04:05Z",
    }
    assert [section["key"] for section in schema["sections"]] == ["aspect", "culture", "notes"]
    printed = capsys.readouterr().out.splitlines()
    assert f"commit {repository.first_commit}" in printed
    assert "fields 24" in printed
    assert f"file {out}" in printed


def test_local_clone_is_read_in_place(repository, working_directory, tmp_path):
    before = sorted(path.name for path in repository.root.iterdir())

    run("--ref", "main", "--out", str(tmp_path / "schema.json"), "--repo", str(repository.root))

    assert sorted(path.name for path in repository.root.iterdir()) == before
    assert list(working_directory.iterdir()) == []


def test_two_runs_on_one_commit_write_identical_files(repository, tmp_path):
    first = tmp_path / "first.json"
    second = tmp_path / "second.json"

    run("--ref", "main", "--out", str(first), "--repo", str(repository.root))
    run("--ref", repository.first_commit, "--out", str(second), "--repo", str(repository.root))

    as_branch = json.loads(first.read_text(encoding="utf-8"))
    as_commit = json.loads(second.read_text(encoding="utf-8"))
    assert as_branch["sections"] == as_commit["sections"]

    run("--ref", "main", "--out", str(second), "--repo", str(repository.root))
    assert first.read_bytes() == second.read_bytes()


def test_commit_given_by_its_short_identifier(repository, tmp_path):
    out = tmp_path / "schema.json"

    status = run("--ref", repository.first_commit[:8], "--out", str(out), "--repo", str(repository.root))

    assert status == 0
    assert json.loads(out.read_text(encoding="utf-8"))["source"]["commit"] == repository.first_commit


def test_failing_run_leaves_the_earlier_file_unchanged(repository, tmp_path, capsys):
    out = tmp_path / "schema.json"
    run("--ref", "main", "--out", str(out), "--repo", str(repository.root))
    earlier = out.read_bytes()
    repository.write("plant.scheme", BROKEN)
    repository.commit("broken scheme", "2026-01-03T00:00:00+00:00")
    capsys.readouterr()

    status = run("--ref", "main", "--out", str(out), "--repo", str(repository.root))

    assert status == 1
    assert out.read_bytes() == earlier
    assert [path.name for path in tmp_path.iterdir() if path.is_file()] == ["schema.json"]
    captured = capsys.readouterr()
    assert captured.err.strip() == "botascopia-schema: plant.scheme:3: unknown definition 'missing'"
    assert captured.out == ""


def test_failing_run_writes_no_file(repository, tmp_path):
    repository.write("plant.scheme", "plant := {\n  aspect: & ;\n};\n")
    repository.commit("unknown construct", "2026-01-03T00:00:00+00:00")
    out = tmp_path / "schema.json"

    status = run("--ref", "main", "--out", str(out), "--repo", str(repository.root))

    assert status == 1
    assert list(tmp_path.glob("*schema.json*")) == []


def test_remote_repository_is_cloned_then_updated(repository, working_directory, tmp_path):
    address = repository.root.as_uri()
    out = tmp_path / "schema.json"

    assert run("--ref", "main", "--out", str(out), "--repo", address) == 0

    first = json.loads(out.read_text(encoding="utf-8"))
    assert first["source"]["repository"] == address
    assert first["source"]["commit"] == repository.first_commit
    assert (working_directory / "inputs" / "botascopia" / "model" / ".git").exists()

    repository.write("culture.scheme", (SCHEME / "culture.scheme").read_text(encoding="utf-8") + "\nextra := text;\n")
    second_commit = repository.commit("another definition", "2026-01-04T00:00:00+00:00")

    assert run("--ref", "main", "--out", str(out), "--repo", address) == 0
    assert json.loads(out.read_text(encoding="utf-8"))["source"]["commit"] == second_commit

    assert run("--ref", repository.first_commit, "--out", str(out), "--repo", address) == 0
    assert json.loads(out.read_text(encoding="utf-8"))["source"]["commit"] == repository.first_commit


def test_unknown_reference(repository, tmp_path, capsys):
    out = tmp_path / "schema.json"

    status = run("--ref", "no-such-branch", "--out", str(out), "--repo", str(repository.root))

    assert status == 1
    assert not out.exists()
    assert "reference 'no-such-branch' not found" in capsys.readouterr().err


def test_repository_without_scheme_files(tmp_path, capsys):
    empty = SchemeRepository(tmp_path / "empty")
    for file in empty.scheme.glob("*.scheme"):
        file.unlink()
    empty.commit("no scheme", "2026-01-05T00:00:00+00:00")

    status = run("--ref", "main", "--out", str(tmp_path / "schema.json"), "--repo", str(empty.root))

    assert status == 1
    assert "has no .scheme file in schemes/common" in capsys.readouterr().err


@pytest.mark.parametrize("arguments", [["--out", "schema.json"], ["--ref", "main"], []])
def test_missing_option_is_a_usage_error(arguments):
    with pytest.raises(SystemExit) as raised:
        main(arguments)

    assert raised.value.code == 2


def test_help_lists_the_options(capsys):
    with pytest.raises(SystemExit) as raised:
        main(["--help"])

    assert raised.value.code == 0
    shown = capsys.readouterr().out
    assert all(option in shown for option in ("--ref", "--out", "--repo"))
