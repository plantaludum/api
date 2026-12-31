from __future__ import annotations

import re
from dataclasses import dataclass

from .errors import Location, SchemeError

IDENT = "ident"
STRING = "string"
END = "end"

# ":=" comes first so that it is not read as ":" followed by an unknown "=".
_PUNCTUATION = (":=", "{", "}", "[", "]", "(", ")", ";", ":", "|", "!", "$", "?", "*", "@")

# Names of the scheme are unaccented words. Option keys such as "11+" and "connate<50%", and
# the "-" of a range, are read as identifiers too, and the parser tells them apart.
_IDENT = re.compile(r"[A-Za-z0-9_+<>=%-]+")


@dataclass(frozen=True)
class Token:
    kind: str
    text: str
    location: Location


def tokenize(source: str, file: str) -> list[Token]:
    tokens: list[Token] = []
    position = 0
    line = 1
    length = len(source)
    while position < length:
        char = source[position]
        if char == "\n":
            line += 1
            position += 1
        elif char.isspace():
            position += 1
        elif char == "#" or source.startswith("//", position):
            end = source.find("\n", position)
            position = length if end == -1 else end
        elif char == '"':
            end = source.find('"', position + 1)
            if end == -1:
                raise SchemeError(Location(file, line), "text without its closing quote")
            text = source[position + 1 : end]
            tokens.append(Token(STRING, text, Location(file, line)))
            line += text.count("\n")
            position = end + 1
        else:
            punctuation = next((p for p in _PUNCTUATION if source.startswith(p, position)), None)
            if punctuation is not None:
                tokens.append(Token(punctuation, punctuation, Location(file, line)))
                position += len(punctuation)
                continue
            match = _IDENT.match(source, position)
            if match is None:
                raise SchemeError(Location(file, line), f"unknown character {char!r}")
            tokens.append(Token(IDENT, match.group(), Location(file, line)))
            position = match.end()
    tokens.append(Token(END, "", Location(file, line)))
    return tokens
