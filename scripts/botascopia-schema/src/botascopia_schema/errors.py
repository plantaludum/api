from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Location:
    file: str
    line: int

    def __str__(self) -> str:
        return f"{self.file}:{self.line}"


class SchemeError(Exception):
    """A scheme file that the script cannot read, with the place of the problem."""

    def __init__(self, location: Location, message: str) -> None:
        super().__init__(f"{location}: {message}")
        self.location = location
        self.message = message


class RepositoryError(Exception):
    """The scheme repository cannot be fetched, or the reference does not exist in it."""
