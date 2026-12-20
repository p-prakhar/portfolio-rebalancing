"""Groww mutual fund holdings and order history. Only the resulting open lots leave this importer."""
from __future__ import annotations

import math
import re
from collections import defaultdict, deque
from dataclasses import dataclass
from datetime import date

import pandas as pd

from . import amfi, mf

KIND = "groww_mf"
FIELDS = {
    "name": ("scheme name", "fund name", "mutual fund name", "mutual fund", "scheme", "fund", "name of scheme",
             "name of the scheme", "scheme name plan option", "scheme name plan", "name"),
    "code": ("amfi code", "amfi scheme code", "amfi", "scheme code"),
    "isin": ("isin", "isin code", "scheme isin", "isin number"),
    "folio": ("folio number", "folio no", "folio", "folio id"),
    "plan": ("plan", "plan type", "scheme plan"),
    "option": ("option", "scheme option", "dividend option"),
    "units": ("units", "no of units", "number of units", "units held", "unit balance", "balance units", "units allotted",
              "allotted units", "total units", "available units", "units available", "units in balance",
              "no of units held", "unit balance as on date", "quantity", "qty", "unit"),
    "cost": ("invested value", "amount invested", "invested amount", "total invested amount", "invested",
             "investment amount", "cost value", "total investment", "cost of investment", "purchase value", "investment value"),
    "avg": ("average nav", "avg nav", "average cost", "avg cost", "average price", "avg price", "avg buy price",
            "average buy price", "average purchase nav", "avg purchase nav", "average buy nav", "avg buy nav", "purchase nav", "buy nav", "average cost per unit"),
    "nav": ("transaction nav", "order nav", "nav", "nav per unit", "price per unit"),
    "amount": ("transaction amount", "order amount", "amount", "net amount", "value", "order value"),
    "bought": ("purchase date", "buy date", "date of purchase", "investment date"),
    "date": ("allotment date", "nav date", "transaction date", "order execution date", "execution date and time",
             "order date", "order date and time", "date"),
    "side": ("transaction type", "order type", "transaction", "buy sell", "type", "txn type", "buy or sell"),
    "status": ("order status", "transaction status", "status"),
    "id": ("order id", "groww order id", "transaction id", "transaction number", "order number"),
}


def _label(v) -> str:
    return " ".join(w for w in re.findall(r"[a-z0-9]+", str(v).lower()) if w not in ("inr", "rs", "rupees"))


def columns(headers) -> dict:
    labels = {_label(h): h for h in headers}
    return {field: next(labels[k] for k in names if k in labels)
            for field, names in FIELDS.items() if any(k in labels for k in names)}


def is_fund_table(headers) -> bool:
    cols = columns(headers)
    if "units" not in cols:
        return False
    if "name" in cols and _label(cols["name"]) != "name":
        return True
    return ("code" in cols or "folio" in cols or "nav" in cols) and ("name" in cols or "code" in cols or "isin" in cols)


def _text(v) -> str:
    return "" if pd.isna(v) or str(v).strip() in {"", "-", "--"} else str(v).strip()


def _number(v) -> float | None:
    raw = re.sub(r"^(?:₹|inr|rs\.?)\s*", "", _text(v).replace(",", ""), flags=re.I)
    try:
        amount = float(raw)
        return amount if math.isfinite(amount) else None
    except ValueError:
        return None


_BUYS = {"buy", "purchase", "sip", "sip purchase", "systematic investment plan", "additional purchase",
         "new purchase", "one time", "one time investment", "lumpsum", "lump sum", "switch in", "stp in", "reinvestment", "idcw reinvestment"}
_SELLS = {"sell", "redeem", "redemption", "withdrawal", "switch out", "stp out", "swp", "systematic withdrawal plan"}
_DONE = {"complete", "completed", "success", "successful", "executed", "processed", "allotted", "confirmed", "settled", "redeemed"}
_IGNORE = {"cancelled", "canceled", "failed", "rejected", "pending", "in progress", "processing", "placed", "reversed"}


@dataclass(frozen=True)
class Entry:
    fund: tuple[str, str, str]
    folio: str
    day: date | None
    units: float
    price: float


def read_reports(frames: list[pd.DataFrame]) -> tuple[list[Entry], list[str]]:
    entries, warnings, seen = [], [], {}
    skipped = 0
    for df in frames:
        cols = columns(df.columns)
        orders = "side" in cols
        if orders and _label(cols["side"]) == "type" and ("cost" in cols or "avg" in cols):
            # A holdings sheet may use Type for the asset class instead of a transaction side.
            orders = any(_label(x) in _BUYS | _SELLS for x in df[cols["side"]].dropna())
        if not orders and len(frames) > 1:
            raise ValueError("Choose a single Groww holdings statement. Import order histories separately.")
        if orders and not ("date" in cols or "bought" in cols):
            raise ValueError("The order history needs a transaction or order date.")
        if not orders and not ("cost" in cols or "avg" in cols):
            raise ValueError("Use a Groww holdings report with invested value or average purchase NAV. Current value cannot give the purchase cost.")
        dated = cols.get("date" if orders and "date" in cols else "bought")
        for i, row in enumerate(df.to_dict("records"), 1):
            def get(field):
                return _text(row.get(cols.get(field)))

            name = get("name")
            if _label(name) in {"total", "sub total", "subtotal", "grand total", "fund name", "scheme name"}:
                continue
            if not get("units") and not any(get(f) for f in ("cost", "avg", "amount", "side", "isin", "code")):
                continue
            label = f"Groww row {i}"
            status = _label(get("status"))
            if orders and status in _IGNORE:
                skipped += 1
                continue
            if orders and "status" in cols and status not in _DONE:
                raise ValueError(f"{label} has an unrecognised order status. Check that all orders are final.")
            side = _label(get("side"))
            if orders and side not in _BUYS | _SELLS:
                raise ValueError(f"{label} needs a supported purchase, SIP, redemption or switch type.")
            sale = orders and side in _SELLS
            qty = _number(get("units"))
            if qty == 0 and not orders:
                continue
            if not qty or (qty < 0 and not sale):
                raise ValueError(f"{label} needs valid units. Check the statement.")
            qty = abs(qty)
            code = re.sub(r"\.0$", "", get("code"))
            isin = get("isin").upper()
            if not (name or code or isin):
                raise ValueError(f"{label} is missing the scheme name or identifier.")
            for field in ("plan", "option"):
                if get(field) and _label(get(field)) not in _label(name):
                    name += " " + get(field)
            fund = (name.strip() or isin or code, isin, code)
            raw_date = _text(row.get(dated))
            day = None
            if raw_date:
                parsed = pd.to_datetime(raw_date, dayfirst=not bool(re.match(r"^\d{4}[-/]", raw_date)), format="mixed", errors="coerce")
                if pd.isna(parsed) or parsed.date() > date.today():
                    raise ValueError(f"{label} has an invalid or future purchase or transaction date.")
                day = parsed.date()
            elif orders:
                raise ValueError(f"{label} is missing its order date. Choose the full order history.")
            price = 0.0
            if not sale:
                amount = _number(get("amount")) if orders else None
                if amount is None:
                    amount = _number(get("cost"))
                price = amount / qty if amount is not None else _number(get("nav" if orders else "avg"))
                if not price or price <= 0 or not math.isfinite(price * qty):
                    raise ValueError(f"{label} needs the invested amount or purchase NAV.")
            entry = Entry(fund, get("folio"), day, -qty if sale else qty, price)
            if orders and get("id"):
                key = (get("id"), fund, sale)
                if key in seen:
                    if seen[key] != entry:
                        raise ValueError(f"{label} conflicts with another row for the same order. Check the exports.")
                    skipped += 1
                    continue
                seen[key] = entry
            elif len(frames) > 1:
                raise ValueError("Overlapping orders cannot be checked without order IDs. Pick one complete order report.")
            entries.append(entry)
    if skipped:
        warnings.append(f"Left out {skipped} unfilled or repeated order(s).")
    if not entries:
        raise ValueError("No fund units or completed orders found. Check the report and date range.")
    return entries, warnings


def resolve(entries: list[Entry], choices: dict):
    directory = amfi.directory()
    matched, questions = {}, []
    for i, fund in enumerate(dict.fromkeys(e.fund for e in entries)):
        key = f"fund_{i}"
        scheme = directory.match(*fund, choice=choices.get(key, ""))
        if scheme:
            matched[fund] = scheme
        else:
            questions.append({"key": key, "name": fund[0], "candidates": directory.search(fund[0], suggest=True)})
    return matched, questions


def open_lots(entries: list[Entry], matched: dict, approx: date | None):
    """Redeem oldest units in the same folio. Never persist account, folio or order identifiers."""
    book = defaultdict(deque)
    schemes = {}
    for e in sorted(entries, key=lambda e: (e.day or approx, e.units < 0)):
        scheme = matched[e.fund]
        symbol = mf.symbol_for(scheme.code)
        schemes[symbol] = scheme
        queue = book[symbol, e.folio]
        if e.units > 0:
            queue.append({"symbol": symbol, "qty": e.units, "price": e.price,
                          "buy_date": str(e.day or approx), "source": KIND, **({"estimated": True} if not e.day else {})})
            continue
        left = -e.units
        while queue and left > 1e-8:
            take = min(queue[0]["qty"], left)
            queue[0]["qty"] = round(queue[0]["qty"] - take, 8)
            left -= take
            if queue[0]["qty"] <= 1e-8:
                queue.popleft()
        if left > 1e-8:
            raise ValueError(f"{scheme.name} has redemptions without enough earlier purchases in that folio. Export from the first purchase or use holdings.")
    lots = [lot for queue in book.values() for lot in queue]
    meta = {}
    for lot in sorted(lots, key=lambda l: l["buy_date"]):
        sym = lot["symbol"]
        if sym not in meta:
            s = schemes[sym]
            meta[sym] = dict(mf.asset_meta(s.code, s.name, s.category, date.fromisoformat(lot["buy_date"])),
                             instrument="fund", broker="Groww")
    return lots, meta, sorted(schemes)
