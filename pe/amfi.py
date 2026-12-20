"""Look up fund identifiers locally in AMFI's public directory. No broker fields go into requests."""
from __future__ import annotations

import re
import time
from collections import defaultdict
from dataclasses import dataclass
from functools import lru_cache

from . import mf

URL = "https://portal.amfiindia.com/spages/NAVAll.txt"


def _key(name: str) -> str:
    words = re.findall(r"[a-z0-9]+", name.lower().replace("&", " and "))
    # Groww often omits "plan" and "option". Preserve plan type, distribution and every index digit.
    return " ".join(w for w in words if w not in {"plan", "option"})


@dataclass(frozen=True)
class Scheme:
    code: str
    name: str
    category: str
    isins: tuple[str, ...]


class Directory:
    def __init__(self, text: str):
        self.codes = {}
        self.by_isin = defaultdict(list)
        self.by_name = defaultdict(list)
        category = ""
        for line in text.splitlines():
            if ";" not in line:
                if "Schemes(" in line.replace(" ", ""):
                    category = line.partition("(")[2].strip().removesuffix(")")
                continue
            fields = [s.strip() for s in line.split(";")]
            # Current layout has separate plan and option columns. Older lists include both in the name.
            if len(fields) not in (6, 8) or not fields[0].isdigit() or not fields[3]:
                continue
            name = " - ".join(s for s in fields[3:-2] if s and s != "-")
            isins = tuple(s.upper() for s in fields[1:3] if s and s != "-")
            scheme = Scheme(fields[0], name, category, isins)
            self.codes[scheme.code] = scheme
            self.by_name[_key(name)].append(scheme)
            for isin in isins:
                self.by_isin[isin].append(scheme)
        if not self.codes:
            raise ValueError("AMFI returned no schemes")

    def match(self, name: str, isin: str, code: str, choice: str = "") -> Scheme | None:
        if code or isin:
            candidates = [self.codes[code]] if code in self.codes else self.by_isin.get(isin, [])
            candidates = [s for s in candidates if (not code or s.code == code) and (not isin or isin in s.isins)]
            if not candidates:
                raise ValueError(f"Check the ISIN or AMFI code for {name}. It does not match the AMFI directory.")
        else:
            candidates = self.by_name.get(_key(name), [])
            # Even a single incomplete label is unsafe when another plan has been renamed or retired.
            if not {"direct", "regular"}.intersection(_key(name).split()) or not {"growth", "idcw"}.intersection(_key(name).split()):
                candidates = []
        if choice:
            selected = self.codes.get(choice)
            if not selected or ((isin or code) and selected not in candidates):
                raise ValueError("That fund selection is no longer available. Check the statement and try again.")
            return selected
        if len(candidates) == 1:
            scheme = candidates[0]
            for pair in ({"direct", "regular"}, {"growth", "idcw"}):
                requested = pair.intersection(_key(name).split())
                actual = pair.intersection(_key(scheme.name).split())
                if requested and actual and requested != actual:
                    raise ValueError(f"The plan in {name} conflicts with its identifier. Check the statement.")
            return scheme
        return None

    def search(self, query: str, *, suggest=False) -> list[dict]:
        """Suggestions require a tap. A typed query matches all words, an ISIN or a scheme code."""
        words = set(_key(query).split())
        if not words:
            return []
        terms = words - {"direct", "regular", "growth", "idcw", "fund", "and", "the"}
        found = []
        for key, schemes in self.by_name.items():
            tokens = set(key.split())
            matches = len(words & tokens)
            related = bool(terms) and len(terms & tokens) >= max(1, (len(terms) * 2 + 2) // 3)
            for s in schemes:
                if query == s.code or query.upper() in s.isins:
                    return [{"code": s.code, "name": s.name}]
                if (suggest and related) or (not suggest and all(w in key for w in words)):
                    found.append((-matches, len(key), s.code, s.name))
        return [{"code": code, "name": name} for _, _, code, name in sorted(found)[:6 if suggest else 20]]


@lru_cache(maxsize=1)
def _load(path, modified: float) -> Directory:
    return Directory(path.read_text(encoding="utf-8"))


def directory() -> Directory:
    path = mf.CACHE / "amfi-nav.txt"
    try:
        if not path.exists() or time.time() - path.stat().st_mtime > 86400:
            import requests
            response = requests.get(URL, timeout=20, headers={"User-Agent": "portfolio-engine"})
            response.raise_for_status()
            text = response.content.decode("utf-8-sig", errors="replace")
            if "Scheme Code;" not in text or not re.search(r"(?m)^\d+;", text):
                raise ValueError("No fund list")
            path.parent.mkdir(parents=True, exist_ok=True)
            tmp = path.with_suffix(".tmp")
            tmp.write_text(text, encoding="utf-8")
            tmp.replace(path)
    except Exception:
        if not path.exists():
            raise ValueError("Could not download the public AMFI fund list. Connect to the internet and try again.") from None
    return _load(path, path.stat().st_mtime)
