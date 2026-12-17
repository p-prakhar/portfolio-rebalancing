"""Settings and holdings loading."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path

import yaml

# PE_HOME moves config/, state/, data/ and reports/ somewhere writable (the Android app sets it to its private storage).
ROOT = Path(os.environ.get("PE_HOME") or Path(__file__).resolve().parent.parent)


@dataclass
class Asset:
    symbol: str
    ticker: str | None
    name: str
    tax_class: str          # in_equity | in_other | in_debt | foreign
    venue: str              # key into settings.costs
    sleeve: str
    currency: str = "INR"
    rotate: bool = True
    equivalent_of: str | None = None
    sell_only: bool = False      # e.g. employer shares in a restricted E*TRADE stock-plan account: can be sold, never bought
    broker: str = ""             # where this holding sits, used in the order steps
    domicile: str | None = None   # US | IE: where the fund is legally based (drives dividend tax and US estate-tax exposure)
    div_yield: float = 0.0        # approx. gross dividend yield; US-domiciled funds lose tax on it every year
    accumulating: bool = False    # income reinvested inside the fund (Irish UCITS Acc lines)
    instrument: str = ""        # stock | fund, independent of allocation sleeve and broker
    employer: bool = False      # runtime flag from the profile
    blackout_until: str = ""

    @property
    def stock_plan(self) -> bool:
        return self.employer or (self.sell_only and self.currency == "USD")

    @property
    def single_stock(self) -> bool:
        return self.stock_plan or (self.instrument == "stock" if self.instrument else self.venue == "nse_stock")



@dataclass
class Settings:
    raw: dict
    assets: dict[str, Asset]

    def __getitem__(self, key):
        return self.raw[key]

    @property
    def tax(self) -> dict:
        return self.raw["tax"]

    @property
    def strategy(self) -> dict:
        return self.raw["strategy"]

    @property
    def timing(self) -> dict:
        return self.raw["timing"]

    def rotatable(self) -> list[str]:
        return [s for s, a in self.assets.items() if a.rotate and s != "CASH"]


@dataclass
class Lot:
    symbol: str
    qty: float
    buy_date: date
    price: float            # INR cost per unit
    adjusted: tuple = ()    # ids of corporate actions already applied to this lot (keeps re-applying idempotent)

    @property
    def cost(self) -> float:
        return self.qty * self.price


@dataclass
class Holdings:
    lots: list[Lot]
    cash_inr: float = 0.0
    realised_this_fy: dict = field(default_factory=dict)
    lrs_remitted_this_fy_inr: float = 0.0
    pending_amounts: list[dict] = field(default_factory=list)  # lots given as amount_inr
    meta: dict[str, dict] = field(default_factory=dict)         # per-symbol overrides for assets not in the universe


def _to_date(x) -> date:
    return x if isinstance(x, date) else date.fromisoformat(str(x))


def load_settings(path: str | Path | None = None) -> Settings:
    path = Path(path or ROOT / "config" / "settings.yaml")
    raw = yaml.safe_load(path.read_text())
    assets = {}
    for a in raw["universe"]:
        assets[a["symbol"]] = Asset(
            symbol=a["symbol"], ticker=a.get("ticker"), name=a.get("name", a["symbol"]),
            tax_class=a["tax_class"], venue=a["venue"], sleeve=a.get("sleeve", "other"),
            currency=a.get("currency", "INR"), rotate=a.get("rotate", True),
            equivalent_of=a.get("equivalent_of"), domicile=a.get("domicile"),
            instrument=a.get("instrument", "stock" if a["venue"] == "nse_stock" or
                             a["symbol"] in ("NVDA", "TSM", "ASML", "AVGO") else "fund"),
            div_yield=float(a.get("div_yield", 0.0)), accumulating=bool(a.get("accumulating", False)),
        )
    return Settings(raw=raw, assets=assets)


def load_holdings(path: str | Path | None = None, apply_actions: bool = True) -> Holdings:
    target_path = Path(path or ROOT / "config" / "holdings.yaml")
    p = target_path
    if not p.exists():   # public repo ships only the example; real holdings stay local
        p = ROOT / "config" / "holdings.example.yaml"
    raw = yaml.safe_load(p.read_text())
    lots, pending, meta = [], [], {}
    for sym, m in (raw.get("assets") or {}).items():
        meta[sym] = dict(m or {})
    for l in raw.get("lots", []):
        extra = {k: l[k] for k in ("ticker", "name", "tax_class", "venue", "currency", "sleeve", "instrument") if k in l}
        if extra:
            meta.setdefault(l["symbol"], {}).update(extra)
        if "qty" in l:
            lots.append(Lot(l["symbol"], float(l["qty"]), _to_date(l["buy_date"]), float(l["price"]),
                            tuple(l.get("adjusted") or ())))
        else:
            pending.append({"symbol": l["symbol"], "buy_date": _to_date(l["buy_date"]),
                            "amount_inr": float(l["amount_inr"])})
    h = Holdings(
        lots=lots, cash_inr=float(raw.get("cash_inr", 0)),
        realised_this_fy=raw.get("realised_this_fy", {}) or {},
        lrs_remitted_this_fy_inr=float(raw.get("lrs_remitted_this_fy_inr", 0)),
        pending_amounts=pending, meta=meta,
    )
    if apply_actions:
        from .corporate_actions import apply_to_holdings, sync_holdings_file
        apply_to_holdings(h)
        if target_path.exists() and target_path == (ROOT / "config" / "holdings.yaml"):
            sync_holdings_file(target_path)
    return h


ETF_HINTS = ("BEES", "ETF", "IETF", "NIF", "SETF", "GOLD", "SILVER", "LIQUID")


def register_assets(settings: Settings, holdings: Holdings) -> list[str]:
    """Make every held symbol known to the engine, guessing sensible defaults for new ones.

    Defaults: NSE-listed (ticker SYMBOL.NS), listed equity tax rules, stock cost model,
    never bought by the rotation. Override per symbol in holdings.yaml (`assets:` block or on
    the lot itself): ticker (e.g. 500325.BO, AAPL), currency USD, tax_class, venue, sleeve.
    """
    added = []
    symbols = {l.symbol for l in holdings.lots} | {p["symbol"] for p in holdings.pending_amounts} | set(holdings.meta)
    for sym in sorted(symbols):
        m = holdings.meta.get(sym, {})
        if sym in settings.assets:
            a = settings.assets[sym]
            for k, v in m.items():
                setattr(a, k, v)
            continue
        usd = m.get("currency") == "USD"
        etf = (m.get("instrument") == "fund" or "ETF" in str(m.get("name", "")).upper()
               or (not usd and any(h in sym.upper() for h in ETF_HINTS)))
        settings.assets[sym] = Asset(
            symbol=sym, ticker=m.get("ticker", sym if usd else f"{sym}.NS"), name=m.get("name", sym),
            tax_class=m.get("tax_class", "foreign" if usd else "in_equity"),
            venue=m.get("venue", "ibkr_us" if usd else ("nse_etf" if etf else "nse_stock")),
            sleeve=m.get("sleeve", "global_equity" if usd else "india_equity"),
            currency="USD" if usd else "INR", rotate=False, sell_only=bool(m.get("sell_only", False)), broker=m.get("broker", ""),
            domicile=m.get("domicile", "US" if usd else None),
            instrument=m.get("instrument", "fund" if etf or m.get("venue") == "nse_etf"
                             else "stock" if usd else ""),
            div_yield=float(m.get("div_yield", 0.0)), accumulating=bool(m.get("accumulating", False)))
        added.append(sym)
    return added


MAX_PRICE_GAP_DAYS = 10     # an amount-only lot is priced at the first close on/after its buy date, but no later than this


def purchase_close(symbol: str, bought: date, prices) -> float:
    """First valid close on or just after the purchase. A distant close changes the cost basis."""
    import math
    if symbol in prices:
        series = prices.loc[str(bought):, symbol].dropna()
        series = series[(series > 0) & (series < math.inf)]
        if not series.empty:
            first = series.index[0].date()
            if (first - bought).days <= MAX_PRICE_GAP_DAYS:
                return float(series.iloc[0])
            raise ValueError(f"No price for {symbol} near {bought}: the price history only starts on {first}.")
    raise ValueError(f"No price for {symbol} on or soon after {bought}.")


def resolve_amount_lots(holdings: Holdings, prices) -> Holdings:
    """Turn `amount_inr` lots into qty/price using the close on (or just after) buy_date.

    If the first available price is long after the purchase (the data source has lost the instrument's history), the
    units and the cost basis would be wrong, and with them every gain, tax figure and backtest. Refuse instead."""
    resolved = []
    for p in holdings.pending_amounts:
        px = purchase_close(p["symbol"], p["buy_date"], prices)
        resolved.append(Lot(p["symbol"], p["amount_inr"] / px, p["buy_date"], px))
    holdings.lots.extend(resolved)
    holdings.pending_amounts = []
    return holdings
