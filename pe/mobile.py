"""JSON bridge between the engine and the Android app (android/).

Every public function takes plain values (a JSON string where the payload is structured) and returns a JSON string:
    {"ok": true, "data": ...}    or    {"ok": false, "kind": "no_holdings", "error": "message a person can read"}
so the app never has to understand Python objects, and the same calls can be tested with pytest on a laptop.

The app sets PE_HOME to its private storage before importing anything from `pe` (see pe/config.py), then calls `init()`,
which copies the shipped config files there. Personal files (holdings, profile, deposits) only ever live in PE_HOME.
"""
from __future__ import annotations

import functools
import hashlib
import json
import logging
import math
import os
import shutil
import tempfile
import zipfile
from datetime import date, timedelta
from pathlib import Path

import yaml

from .config import ROOT, load_holdings, load_settings, purchase_close, register_assets, resolve_amount_lots

log = logging.getLogger(__name__)

CONFIG = ROOT / "config"
STATE = ROOT / "state"
REPORTS = ROOT / "reports"
HOLDINGS = CONFIG / "holdings.yaml"
APP_STATE = STATE / "app.json"
LAST = STATE / "mobile_last.json"
PENDING = STATE / "import_pending.json"
SHIPPED = ("settings.yaml", "asset_classes.yaml", "real_assets.yaml", "corporate_actions.yaml", "holdings.example.yaml")
PERSONAL = ("holdings.yaml", "profile.yaml", "other_assets.yaml", "fds.yaml")
BACKUP_SECTIONS = {"holdings.yaml": "Holdings and cash", "profile.yaml": "Investor profile",
                   "fds.yaml": "Fixed deposits", "other_assets.yaml": "Other assets", "app.json": "Strategy and timing"}
EMPTY_REALISED = {"equity_stcg": 0, "equity_ltcg": 0, "other_stcg": 0, "other_ltcg": 0}

POLICIES = [
    {"id": "core_xs", "name": "Core and momentum satellite", "detail": "Keeps most of the money in a Nifty 50 core and rotates the rest into the strongest assets. The engine default."},
    {"id": "buy_hold", "name": "Buy and hold", "detail": "Never rotates. Only tax harvesting and guardrail warnings."},
    {"id": "custom", "name": "Keep what I own", "detail": "Keeps your own picks and sells only when several warning signs agree."},
    {"id": "core_satellite", "name": "Core and trend satellite", "detail": "Nifty 50 core with a trend-following satellite."},
    {"id": "static_mix", "name": "Fixed mix", "detail": "Fixed weights across equity, gold, US and cash, rebalanced when they drift."},
    {"id": "dual_momentum", "name": "Dual momentum", "detail": "All in equity, gold or cash, whichever trend is strongest."},
    {"id": "xs_momentum", "name": "Momentum rotation", "detail": "Holds the top few assets by 6 and 12 month momentum."},
    {"id": "risk_parity", "name": "Risk parity", "detail": "Weights assets so each adds similar risk. No forecasting."},
    {"id": "trend_vol", "name": "Trend with volatility target", "detail": "Holds assets above their trend and scales down when markets get rough."},
    {"id": "daa", "name": "Defensive asset allocation", "detail": "Uses two canary assets to decide when to go defensive."},
]

STARTERS = [
    {"id": "nifty", "title": "Nifty 50 index ETFs", "detail": "Everything in one or two Nifty 50 ETFs.",
     "split": {"NIFTYBEES": 1.0}, "cash": 0.0},
    {"id": "india_mix", "title": "India equity, gold and some cash", "detail": "Nifty 50, Next 50 and a gold ETF, with a tenth in cash.",
     "split": {"NIFTYBEES": 0.60, "JUNIORBEES": 0.15, "GOLDBEES": 0.15}, "cash": 0.10},
    {"id": "global_mix", "title": "India, US and gold", "detail": "Nifty 50, an India-listed Nasdaq 100 ETF and gold.",
     "split": {"NIFTYBEES": 0.55, "MON100": 0.20, "GOLDBEES": 0.15}, "cash": 0.10},
    {"id": "etf_stock", "title": "Index ETFs plus a stock", "detail": "Two Nifty 50 ETFs and one large company. The sample the engine ships with.",
     "split": {"NIFTYBEES": 0.476, "SETFNIF50": 0.476, "TCS": 0.048}, "cash": 0.0},
    {"id": "cash", "title": "Only cash so far", "detail": "Nothing invested yet. The plan shows where the engine would put it.",
     "split": {}, "cash": 1.0},
]


class ApiError(Exception):
    def __init__(self, kind: str, message: str, **extra):
        super().__init__(message)
        self.kind, self.extra = kind, extra


def _clean(o):
    from .site import _clean as c
    return c(o)


def api(fn, *, plain=False):
    @functools.wraps(fn)
    def wrapper(*a, **k):
        try:
            data = fn(*a, **k)
            return json.dumps({"ok": True, "data": data if plain else _clean(data)}, default=str)
        except ApiError as e:
            return json.dumps({"ok": False, "kind": e.kind, "error": str(e), **e.extra}, default=str)
        except Exception as e:   # anything unexpected still reaches the app as a readable message
            log.exception("%s failed", fn.__name__)
            return json.dumps({"ok": False, "kind": "internal", "error": f"{type(e).__name__}: {e}"})
    return wrapper


def _arg(payload) -> dict:
    if payload is None or payload == "":
        return {}
    return payload if isinstance(payload, dict) else json.loads(str(payload))


def _main():
    import main      # the CLI module holds the orchestration helpers; the app ships it next to the pe package
    return main


# ---------------------------------------------------------------- setup and state
def _ensure_dirs() -> None:
    for d in (CONFIG, STATE, REPORTS, ROOT / "data"):
        d.mkdir(parents=True, exist_ok=True)


def _shipped_dir() -> Path | None:
    try:
        import pe_shipped       # generated by the Android build: a copy of config/*.yaml
        return Path(pe_shipped.__file__).parent
    except Exception:
        return None


@functools.partial(api, plain=True)
def init(setup_only=False):
    """Create the folders and refresh the shipped (non-personal) config files. Safe to call on every app start."""
    _ensure_dirs()
    _rollback_restore()
    _discard_preview()
    src = _shipped_dir()
    if src is not None:
        for name in SHIPPED:
            if (src / name).exists():
                shutil.copyfile(src / name, CONFIG / name)
    return None if setup_only else _status()


def _app_state() -> dict:
    if APP_STATE.exists():
        try:
            return json.loads(APP_STATE.read_text())
        except Exception:
            return {}
    return {}


def _save_app_state(d: dict) -> None:
    _ensure_dirs()
    APP_STATE.write_text(json.dumps(d))


def _settings():
    s = load_settings()
    st = _app_state()
    if st.get("policy"):
        s.strategy["policy"] = st["policy"]
    if "crash_enabled" in st and s.strategy.get("crash") is not None:
        s.strategy["crash"]["enabled"] = bool(st["crash_enabled"])
    if st.get("execution") in ("secretary", "immediate"):
        s.timing["execution"] = st["execution"]
    return s


def _doc() -> dict:
    if HOLDINGS.exists():
        doc = yaml.safe_load(HOLDINGS.read_text()) or {}
    else:
        doc = {}
    doc.setdefault("lots", [])
    doc.setdefault("cash_inr", 0)
    doc.setdefault("realised_this_fy", dict(EMPTY_REALISED))
    doc.setdefault("lrs_remitted_this_fy_inr", 0)
    return doc


def _write_doc(doc: dict) -> None:
    _ensure_dirs()
    if HOLDINGS.exists():
        HOLDINGS.with_suffix(".yaml.bak").write_text(HOLDINGS.read_text())
    for l in doc.get("lots", []):
        l["buy_date"] = str(l["buy_date"])
    HOLDINGS.write_text("# Tax lots (private to this device). One entry per purchase.\n"
                        + yaml.safe_dump(doc, sort_keys=False, default_flow_style=None))


def _status(include_last=True) -> dict:
    from .profile import load_profile
    doc = _doc() if HOLDINGS.exists() else None
    j = _saved_check() if include_last else None
    last = ({"asof": j["asof"], "call": j["verdict"]["call"], "headline": j["verdict"]["headline"], "nav": j["nav"],
             "checked_at": j["checked_at"]} if j else None)
    return {"has_holdings": bool(doc and (doc["lots"] or float(doc.get("cash_inr") or 0) > 0)),
            "has_profile": load_profile() is not None,
            "lots": len(doc["lots"]) if doc else 0,
            "symbols": sorted({l["symbol"] for l in doc["lots"]}) if doc else [],
            "last": last, "settings": _settings_view(), "home": str(ROOT)}


@functools.partial(api, plain=True)
def status(include_last=True):
    return _status(include_last)


# ---------------------------------------------------------------- the daily check
def _require_holdings() -> None:
    if not HOLDINGS.exists():
        raise ApiError("no_holdings", "Add your holdings first: import a file, pick a starting portfolio, or type them in.")


def _materialise(px) -> None:
    """Persist the same verified purchase closes used in the plan."""
    doc = _doc()
    changed = False
    for lot in doc["lots"]:
        if "qty" in lot or "amount_inr" not in lot:
            continue
        price = purchase_close(lot["symbol"], date.fromisoformat(str(lot["buy_date"])), px)
        lot["qty"] = float(lot.pop("amount_inr")) / price
        lot["price"] = price
        changed = True
    if changed:
        _write_doc(doc)


def _context(demo: bool, refresh: bool):
    from .profile import apply_broker_rules
    m = _main()
    _require_holdings()
    settings = _settings()
    prof, tax_note = m._tax_setup(settings)
    h = load_holdings()
    register_assets(settings, h)
    apply_broker_rules(settings, prof)
    try:
        px, vix, fx, note = m.load_data(settings, demo, refresh)
    except Exception as exc:
        from . import yahoo_lite
        detail = "; ".join(yahoo_lite.download_errors()[:2])
        raise ApiError("no_prices", "Could not get market prices. Check the internet connection and try again."
                       + (f" ({detail})" if detail else f" ({type(exc).__name__})"))
    if px.empty or "NIFTYBEES" not in px or px["NIFTYBEES"].dropna().empty:
        raise ApiError("no_prices", "Market prices came back empty. Check the internet connection and try again.")
    warns: list[str] = []
    held = {l.symbol for l in h.lots} | {p["symbol"] for p in h.pending_amounts}
    for s in sorted(held):
        if s != "CASH" and (s not in px or px[s].dropna().empty):
            warns.append(f"{s}: no price found, valued at what you paid. Check the symbol in Portfolio.")
    try:
        resolve_amount_lots(h, px)
    except ValueError as exc:
        raise ApiError("need_lot_details", f"{exc} Open the lot in Portfolio and enter the units and cost per unit from your statement.") from exc
    usd = float(fx.dropna().iloc[-1]) if fx is not None and not fx.dropna().empty else None
    return m, settings, prof, tax_note, h, px, vix, fx, note, usd, warns


def _plan_timing(plan, px, settings):
    """Replay each proposed leg separately using daily prices available at the decision date."""
    from .stopping import secretary_decision

    from .concentration import trading_review
    restricted = trading_review(plan.trades, settings)
    if restricted:
        return [restricted]
    n = settings.timing["window_days"]
    replay = settings.timing["execution"] == "secretary"
    lines = []
    for trade in plan.trades:
        if trade.kind.startswith("harvest"):
            continue
        action = f"{trade.side.upper()} {trade.symbol} at the next session."
        if trade.kind == "risk_exit" and settings.timing["regime_override_secretary"]:
            lines.append(action + " Risk-reduction exit.")
            continue
        if not replay:
            lines.append(action)
            continue
        history = px.loc[:str(plan.as_of), trade.symbol].dropna() if trade.symbol in px else None
        quotes = [] if history is None else list(history[history.gt(0) & history.lt(float("inf"))].tail(n).items())
        if len(quotes) < n:
            lines.append(f"{action} Historical comparison unavailable ({len(quotes)} of {n} prices).")
            continue
        observed = []
        for day, price in quotes:
            observed.append(float(price))
            decision, _ = secretary_decision(observed, n, trade.side)
            if decision == "execute" or len(observed) == n:
                break
        latest_day, latest = quotes[-1]
        lines.append(f"{action} In the last {n} sessions the timing rule would have selected "
                     f"{day:%Y-%m-%d} at {price:.2f}. Latest close ({latest_day:%Y-%m-%d}): {latest:.2f}.")
    return lines


def _build(demo: bool, refresh: bool, backtest: bool) -> dict:
    from . import fd as F, site
    from .engine import make_plan
    from .profile import OtherAsset, load_other, load_profile
    m, settings, prof, tax_note, h, px, vix, fx, note, usd, warns = _context(demo, refresh)
    if backtest and len(px) <= site.replay_lookback(settings):
        raise ApiError("no_prices", "There is too little market history for the report. Refresh prices and try again.")
    realised = m._fy_realised(h, prof)
    mem = m.guard_mem_load()
    plan = make_plan(px.index[-1], h.lots, h.cash_inr, px, vix, settings, realised,
                     lrs_used=h.lrs_remitted_this_fy_inr, usd_inr=usd, guard_mem=mem)
    if not demo:
        m.guard_mem_save(mem)
        _materialise(px)
    timing = _plan_timing(plan, px, settings)
    bt = None
    if backtest:
        from pandas import DateOffset
        start = px.index[-1] - DateOffset(months=12)
        bt = site.replay_portfolio(h, px, vix, settings, start, fx)
    validation = _last_validation()
    fds = F.load()
    others = load_other() + [OtherAsset("fixed_deposit", f.label or f"{f.bank} FD", f.value_on(date.today())) for f in fds]
    price_issue = ""
    if not demo and (date.today() - plan.as_of).days > 7:
        price_issue = f"The latest market close is {plan.as_of}, over a week old. Refresh prices before reviewing orders."
    data = site.build(plan, settings, timing, px, bt, prof, others, validation, note, usd, price_issue=price_issue)
    if backtest and bt is None:
        data["replay_issue"] = "The replay needs at least two market closes after the strategy warm-up period."
    data["tax_note"] = tax_note or ("No income entered, so slab-taxed income is assumed to be at "
                                    f"{settings.tax['slab_rate']:.0%}. Add your income under Profile to make the tax plan exact.")
    data["fds"] = F.summary(fds, settings.tax["slab_rate"], settings.tax["cess"])
    data["fd_banks"] = {k: {"name": v["name"], "where": v["where"], "penalty_note": v["penalty_note"]} for k, v in F.BANKS.items()}
    data["mfs"], data["mf_where"] = [], ""
    if any(l.symbol.startswith("MF") for l in h.lots) and not demo:
        try:
            from . import mf as M
            data["mfs"], data["mf_where"] = M.holdings_report(h.lots, settings), M.WHERE
        except Exception as exc:
            warns.append(f"Mutual fund comparison skipped ({type(exc).__name__}).")
    data["example"] = False
    try:
        data["crash"] = site.crash_block(plan, settings, h, px, vix, usd, realised)
    except Exception as exc:
        data["crash"] = None
        warns.append(f"Crash guard view skipped ({type(exc).__name__}).")
    data["daily_sim"] = data["daily_sim_all"] = data["years"] = None
    data["warnings"] = warns
    data["demo"] = demo
    data["deferred"], data["blocked"] = plan.deferred[:8], plan.blocked[:8]
    data["tax_before"], data["tax_after"] = round(plan.tax_before), round(plan.tax_after)
    data["window_open"] = False
    for factor in data["factors"]:
        if factor["name"] == "Timing":
            if data["stock_window"]:
                continue
            factor["line"] = "Next session" if data["verdict"]["call"] == "REBALANCE" else "No rebalance scheduled"
            factor["detail"] = ("The plan is available now. Historical timing comparisons use the latest "
                                "daily closes when enabled in Settings.")
    data["checked_at"] = _now()
    # the app's copy should not point at shell commands
    for s_ in data.get("steps", []):
        s_.pop("cmd", None)
        s_["detail"] = _appify(s_["detail"])
    data["timing"] = [_appify(t) for t in data.get("timing", [])]
    for g in data.get("guardrails", []):
        g["detail"] = _appify(g["detail"])
    return data


_APP_COPY = (
    ("Open the shell (`python main.py shell`) and re-import", "Re-import"),
    ("Re-import your tradebook in the shell (or edit config/holdings.yaml with your real fills), then run `python main.py reset-window` to close the execution window.",
     "Mark each trade as done in the Plan tab (or re-import your tradebook)."),
    ("Run `python main.py reset-window` after placing the trades.", "Close the window in the Plan tab after placing the trades."),
    ("Run `python main.py shell` and choose profile to set age and risk appetite", "Add your age and risk appetite under Profile"),
    ("Run `income` in the shell", "Add your income under Profile"),
)


def _appify(text: str) -> str:
    for a, b in _APP_COPY:
        text = text.replace(a, b)
    return text


def _now() -> str:
    from datetime import datetime
    return datetime.now().isoformat(timespec="seconds")


def _inputs_key() -> str:
    # Scope cached advice and day-to-day comparisons to the same portfolio and preferences.
    h = hashlib.sha256(b"issuer-review-v1")
    for path in [CONFIG / name for name in PERSONAL] + [APP_STATE]:
        if path.exists():
            h.update(path.name.encode() + b"\0" + hashlib.sha256(path.read_bytes()).digest())
    return h.hexdigest()


def _saved_check() -> dict | None:
    if LAST.exists():
        try:
            saved = json.loads(LAST.read_text())
            if saved.pop("_inputs", None) == _inputs_key():
                return saved
        except (OSError, ValueError):
            pass
    return None


def _atomic_write(path: Path, content: str) -> None:
    f = tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=path.parent, delete=False)
    staged = Path(f.name)
    try:
        with f:
            f.write(content)
        staged.replace(path)
    finally:
        staged.unlink(missing_ok=True)


@api
def check(refresh=False, demo=False):
    """Today's verdict and plan. Fast path: no 12-month replay (see full_report)."""
    data = _build(bool(demo), bool(refresh), backtest=False)
    if not demo:
        _ensure_dirs()
        last = _saved_check()
        if last and last["asof"] == data["asof"]:
            data["previous_check"] = last.get("previous_check")
        elif last and last["asof"] < data["asof"]:
            data["previous_check"] = {"asof": last["asof"], "call": last["verdict"]["call"]}
        _atomic_write(LAST, json.dumps({**_clean(data), "_inputs": _inputs_key()}, default=str))
    return data


@functools.partial(api, plain=True)
def last_check():
    """The saved result of the last check, for an instant first screen. None if there is none."""
    return _saved_check()


@functools.partial(api, plain=True)
def stock_scenario(payload):
    """Read-only what-if. Uses the open review's snapshot, even offline."""
    from .concentration import scenario
    try:
        return scenario(**_arg(payload))
    except (KeyError, TypeError, ValueError) as exc:
        raise ApiError("invalid", f"Check the stock scenario. {exc}") from exc


@api
def full_report(refresh=False, demo=False, track_record=False, native_chart=False):
    """Build the offline report, optionally opening on the historical replay."""
    from . import site
    data = _build(bool(demo), bool(refresh), backtest=True)
    if track_record:
        data["initial_tab"] = "record"
    out = site.render(data, REPORTS / ("track-record.html" if track_record else "index.html"))
    result = {"path": str(out), "title": "Strategy replay" if track_record else "Full report",
              "call": data["verdict"]["call"], "headline": data["verdict"]["headline"]}
    if native_chart:
        result["replay_issue"] = data.get("replay_issue")
        replay = data["backtest"]
        if replay:
            chart = {k: replay[k] for k in ("dates", "series", "summary", "active", "shortened")}
            chart["baseline"], *chart["strategies"] = replay["series"]
            chart["events"] = {
                name: {day["date"]: ("execution" if day["executions"] else
                                     "order" if day["decision"] else "review")
                       for day in timeline}
                for name, timeline in replay["timelines"].items() if name != chart["baseline"]
            }
            result["chart"] = chart
    return result


@api
def reset_window():
    m = _main()
    m.STATE.unlink(missing_ok=True)
    return True


# ---------------------------------------------------------------- holdings
def _asset_names() -> dict:
    s = load_settings()
    names = {k: a.name for k, a in s.assets.items()}
    for sym, m in (_doc().get("assets") or {}).items():
        if m and m.get("name"):
            names[sym] = m["name"]
    return names


def _holdings_view() -> dict:
    doc = _doc()
    names = _asset_names()
    lots = []
    for i, l in enumerate(doc["lots"]):
        row = {"index": i, "symbol": l["symbol"], "name": names.get(l["symbol"], l["symbol"]), "buy_date": str(l["buy_date"]),
               "qty": l.get("qty"), "price": l.get("price"), "amount_inr": l.get("amount_inr"),
               "cost": (float(l["qty"]) * float(l["price"])) if "qty" in l else float(l.get("amount_inr") or 0)}
        if l.get("source") == "groww_mf":
            row.update(source="groww_mf", estimated=bool(l.get("estimated")))
        lots.append(row)
    return {"lots": lots, "cash_inr": float(doc.get("cash_inr") or 0), "realised_this_fy": doc.get("realised_this_fy") or dict(EMPTY_REALISED),
            "lrs_remitted_this_fy_inr": float(doc.get("lrs_remitted_this_fy_inr") or 0), "assets": doc.get("assets") or {},
            "exists": HOLDINGS.exists()}


@api
def holdings():
    return _holdings_view()


def _fx_on(d: date, given: float | None = None) -> float:
    if given:
        return float(given)
    try:
        from .etrade import fx_lookup
        return fx_lookup()(d)
    except Exception:
        raise ApiError("need_usd_inr", "Could not look up the USD/INR rate. Enter the rate to use.", needs=["usd_inr"])


def _lot_from(p: dict) -> tuple[dict, dict]:
    """Validate one manual lot. Returns (lot, asset meta for the symbol or {})."""
    from .anyimport import clean_symbol
    sym = clean_symbol(p.get("symbol", ""))
    if not sym:
        raise ApiError("invalid", "Enter a symbol.")
    try:
        d = date.fromisoformat(str(p.get("buy_date") or date.today())[:10])
    except ValueError:
        raise ApiError("invalid", "Use a date like 2024-08-14.")
    if d > date.today():
        raise ApiError("invalid", "The purchase date is in the future.")
    meta: dict = {}
    usd = str(p.get("currency") or "").upper() == "USD"
    if p.get("mf_code"):
        from . import mf as M
        code = str(p["mf_code"])
        sym = M.symbol_for(code)
        name = p.get("name") or sym
        try:
            cat = M.scheme_meta(code).get("scheme_category", "")
        except Exception:
            cat = ""
        meta = M.asset_meta(code, name, cat, d)
        if not p.get("qty"):
            amt = float(p.get("amount_inr") or 0)
            if amt <= 0:
                raise ApiError("invalid", "Enter the amount invested, or units and NAV.")
            try:
                nav = M.nav_series(code)
            except Exception:
                raise ApiError("no_prices", "Could not fetch the fund's NAV history. Check the connection, or enter units and NAV.")
            px = float(nav[:str(d)].iloc[-1]) if len(nav[:str(d)]) else float(nav.iloc[0])
            return {"symbol": sym, "qty": round(amt / px, 4), "buy_date": str(d), "price": round(px, 4)}, {sym: meta}
    else:
        for k in ("ticker", "name", "tax_class", "venue", "sleeve", "instrument"):
            if p.get(k):
                meta[k] = p[k]
        if usd:
            meta["currency"] = "USD"
    qty, price, amt = p.get("qty"), p.get("price"), p.get("amount_inr")
    if qty not in (None, "") and price not in (None, ""):
        qty, price = float(qty), float(price)
        if qty <= 0 or price <= 0:
            raise ApiError("invalid", "Quantity and price must be above zero.")
        if usd and str(p.get("price_currency") or "USD").upper() == "USD":
            price *= _fx_on(d, p.get("usd_inr"))
        lot = {"symbol": sym, "qty": round(qty, 6), "buy_date": str(d), "price": round(price, 4)}
    elif amt not in (None, ""):
        amt = float(amt)
        if amt <= 0:
            raise ApiError("invalid", "The amount must be above zero.")
        lot = {"symbol": sym, "buy_date": str(d), "amount_inr": amt}
    else:
        raise ApiError("invalid", "Enter quantity and price, or the amount invested.")
    return lot, ({sym: meta} if meta else {})


@api
def add_lot(payload):
    """payload: {symbol, buy_date, qty+price | amount_inr, currency?, usd_inr?, mf_code?, name?, ticker?}"""
    lot, meta = _lot_from(_arg(payload))
    doc = _doc()
    doc["lots"].append(lot)
    if meta:
        for sym, fields in meta.items():
            doc.setdefault("assets", {}).setdefault(sym, {}).update(fields)
    _write_doc(doc)
    return _holdings_view()


@api
def update_lot(index, payload):
    doc = _doc()
    i = int(index)
    if not 0 <= i < len(doc["lots"]):
        raise ApiError("invalid", "That lot no longer exists.")
    p = _arg(payload)
    p.setdefault("price_currency", "INR")     # an existing lot's price is already in rupees
    lot, meta = _lot_from(p)
    old = doc["lots"][i]
    if old["symbol"] == lot["symbol"]:
        # A quantity edit must preserve broker metadata and split/demerger markers.
        lot = {**{k: v for k, v in old.items() if k not in ("qty", "price", "amount_inr")}, **lot}
        if old.get("source") == "groww_mf":
            # A date correction alone must retain fractional units and the exact invested amount.
            for field in ("qty", "price"):
                if field in lot and p.get(field) not in (None, "") and float(p[field]) == old.get(field):
                    lot[field] = old[field]
            if str(old["buy_date"]) != lot["buy_date"]:
                lot.pop("estimated", None)
    doc["lots"][i] = lot
    if meta:
        for sym, fields in meta.items():
            doc.setdefault("assets", {}).setdefault(sym, {}).update(fields)
    _write_doc(doc)
    return _holdings_view()


@api
def delete_lot(index):
    doc = _doc()
    i = int(index)
    if not 0 <= i < len(doc["lots"]):
        raise ApiError("invalid", "That lot no longer exists.")
    doc["lots"].pop(i)
    _write_doc(doc)
    return _holdings_view()


@api
def delete_symbol(symbol):
    doc = _doc()
    doc["lots"] = [l for l in doc["lots"] if l["symbol"] != symbol]
    (doc.get("assets") or {}).pop(symbol, None)
    _write_doc(doc)
    return _holdings_view()


@api
def set_account(payload):
    """payload: any of {cash_inr, lrs_remitted_this_fy_inr, realised_this_fy: {equity_stcg, equity_ltcg, other_stcg, other_ltcg}}"""
    p = _arg(payload)
    doc = _doc()
    if "cash_inr" in p:
        doc["cash_inr"] = max(0.0, float(p["cash_inr"]))
    if "lrs_remitted_this_fy_inr" in p:
        doc["lrs_remitted_this_fy_inr"] = max(0.0, float(p["lrs_remitted_this_fy_inr"]))
    if "realised_this_fy" in p:
        doc["realised_this_fy"] = {k: float((p["realised_this_fy"] or {}).get(k, 0) or 0) for k in EMPTY_REALISED}
    _write_doc(doc)
    return _holdings_view()


@api
def clear_holdings():
    """Start over: removes every lot (a .bak copy is kept), keeps the profile."""
    if HOLDINGS.exists():
        HOLDINGS.with_suffix(".yaml.bak").write_text(HOLDINGS.read_text())
        HOLDINGS.unlink()
    LAST.unlink(missing_ok=True)
    _main().STATE.unlink(missing_ok=True)
    return _status()


@api
def starters():
    return STARTERS


@api
def apply_starter(payload):
    """payload: {id, amount_inr, buy_date}. Replaces the holdings with amount-only lots; units are worked out at the first check."""
    p = _arg(payload)
    st = next((s for s in STARTERS if s["id"] == p.get("id")), None)
    if st is None:
        raise ApiError("invalid", "Unknown starting portfolio.")
    amount = float(p.get("amount_inr") or 0)
    if amount <= 0:
        raise ApiError("invalid", "Enter roughly how much the portfolio is worth.")
    d = date.fromisoformat(str(p.get("buy_date") or (date.today() - timedelta(days=400)))[:10])
    if d > date.today():
        raise ApiError("invalid", "The purchase date is in the future.")
    doc = {"lots": [{"symbol": s, "buy_date": str(d), "amount_inr": round(amount * w, 2)} for s, w in st["split"].items()],
           "cash_inr": round(amount * st["cash"], 2), "realised_this_fy": dict(EMPTY_REALISED), "lrs_remitted_this_fy_inr": 0}
    _write_doc(doc)
    LAST.unlink(missing_ok=True)
    return _status()


@api
def apply_trade(payload):
    """Record a trade you actually placed. payload: {symbol, side: buy|sell, qty, price (INR per unit), date?}.
    Sells remove the oldest lots first (FIFO) and add the gain to this year's realised totals; cash moves with the trade."""
    from .config import Lot
    from .tax import bucket_for, is_long_term
    p = _arg(payload)
    sym, side = str(p.get("symbol", "")).upper(), str(p.get("side", "")).lower()
    try:
        qty, price = float(p.get("qty") or 0), float(p.get("price") or 0)
        d = date.fromisoformat(str(p.get("date") or date.today())[:10])
    except (TypeError, ValueError):
        raise ApiError("invalid", "Check the quantity, price and trade date on the confirmation.")
    if not sym or side not in ("buy", "sell") or not math.isfinite(qty * price) or qty <= 0 or price <= 0:
        raise ApiError("invalid", "Enter the quantity and the price you got.")
    if d > date.today():
        raise ApiError("invalid", "Enter the date of a completed trade.")
    doc = _doc()
    if sym == "CASH":
        return _holdings_view()       # parking money in the cash sleeve changes nothing in the lots
    if any(l["symbol"] == sym and "qty" not in l for l in doc["lots"]):
        raise ApiError("invalid", f"{sym} still has an amount-only lot. Run a check first so its units are known.")
    if side == "buy":
        cash = float(doc.get("cash_inr") or 0)
        if qty * price > cash + 0.005:
            raise ApiError("invalid", "This purchase exceeds the cash recorded. Record the funding sale or update Cash ready to invest in Portfolio first.")
        doc["lots"].append({"symbol": sym, "qty": round(qty, 6), "buy_date": str(d), "price": round(price, 4)})
        doc["cash_inr"] = max(0.0, cash - qty * price)
    else:
        settings = _settings()
        register_assets(settings, load_holdings())
        tax_class = settings.assets[sym].tax_class if sym in settings.assets else "in_equity"
        own = sorted((l for l in doc["lots"] if l["symbol"] == sym and str(l["buy_date"]) <= str(d)),
                     key=lambda l: str(l["buy_date"]))
        have = sum(float(l["qty"]) for l in own)
        if qty > have + 1e-6:
            raise ApiError("invalid", f"Your recorded lots contain {have:g} {sym} units available on {d}. Check the quantity and trade date.")
        left, realised = qty, doc.get("realised_this_fy") or dict(EMPTY_REALISED)
        for l in own:
            if left <= 1e-9:
                break
            take = min(float(l["qty"]), left)
            lot = Lot(sym, take, date.fromisoformat(str(l["buy_date"])[:10]), float(l["price"]))
            b = bucket_for(tax_class, is_long_term(lot, tax_class, d, settings))
            key = {"eq_st": "equity_stcg", "eq_lt": "equity_ltcg", "oth_lt": "other_ltcg"}.get(b, "other_stcg")
            realised[key] = round(float(realised.get(key, 0) or 0) + take * (price - float(l["price"])), 2)
            l["qty"] = round(float(l["qty"]) - take, 6)
            left -= take
        doc["lots"] = [l for l in doc["lots"] if "qty" not in l or float(l["qty"]) > 1e-9]
        doc["realised_this_fy"] = realised
        doc["cash_inr"] = float(doc.get("cash_inr") or 0) + qty * price
    _write_doc(doc)
    return _holdings_view()


# ---------------------------------------------------------------- search
@api
def search_symbols(q):
    """Known universe first, then an online lookup. [{symbol, name, where, currency, ticker}]"""
    q = str(q or "").strip()
    out, seen = [], set()
    if not q:
        return out
    s = load_settings()
    ql = q.lower()
    for sym, a in s.assets.items():
        if sym != "CASH" and (ql in sym.lower() or ql in a.name.lower()):
            out.append({"symbol": sym, "name": a.name, "where": "India" if a.currency == "INR" else "US / global", "currency": a.currency, "ticker": a.ticker})
            seen.add(sym)
    try:
        from . import yahoo_lite
        for r in yahoo_lite.search(q):
            t = r["ticker"]
            if t.endswith(".NS"):
                row = {"symbol": t[:-3], "name": r["name"], "where": "NSE", "currency": "INR", "ticker": t}
            elif t.endswith(".BO"):
                row = {"symbol": t[:-3], "name": r["name"], "where": "BSE", "currency": "INR", "ticker": t}
            elif "." not in t and "=" not in t and "^" not in t:
                row = {"symbol": t, "name": r["name"], "where": r["exchange"] or "US", "currency": "USD", "ticker": t}
            else:
                continue
            if row["symbol"] not in seen:
                row["instrument"] = "stock" if r.get("type") == "EQUITY" else "fund"
                seen.add(row["symbol"])
                out.append(row)
    except Exception:
        pass        # offline: the universe matches are still useful, and any NSE symbol can be typed as is
    return out[:20]


@api
def search_funds(q):
    from . import mf as M
    try:
        hits = M.search(str(q))[:20]
    except Exception as exc:
        raise ApiError("no_prices", f"Fund search needs the internet ({type(exc).__name__}).")
    return [{"code": str(h["schemeCode"]), "name": h["schemeName"], "regular": M.is_regular(h["schemeName"])} for h in hits]


# ---------------------------------------------------------------- imports
def _summarise(lots: list[dict], names: dict) -> list[dict]:
    by: dict[str, dict] = {}
    for l in lots:
        r = by.setdefault(l["symbol"], {"symbol": l["symbol"], "name": names.get(l["symbol"], l["symbol"]), "qty": 0.0, "cost": 0.0, "lots": 0,
                                        "first": str(l["buy_date"]), "last": str(l["buy_date"])})
        r["lots"] += 1
        if "qty" in l:
            r["qty"] += float(l["qty"])
            r["cost"] += float(l["qty"]) * float(l["price"])
        else:
            r["cost"] += float(l["amount_inr"])
        r["first"], r["last"] = min(r["first"], str(l["buy_date"])), max(r["last"], str(l["buy_date"]))
    return sorted(by.values(), key=lambda r: -r["cost"])


def _preview(kind: str, lots: list[dict], meta: dict, warns: list[str], replace: list[str] | None = None, doc: dict | None = None,
             profile_ticker: str = "", backup: dict | None = None) -> dict:
    names = _asset_names()
    names.update({s: m["name"] for s, m in (meta or {}).items() if m.get("name")})
    pend = {"kind": kind, "lots": lots, "meta": meta or {}, "replace_symbols": replace if replace is not None else sorted({l["symbol"] for l in lots}),
            "doc": doc, "profile_ticker": profile_ticker, "backup": backup}
    _ensure_dirs()
    _atomic_write(PENDING, json.dumps(pend, default=str))
    existing = {l["symbol"] for l in _doc()["lots"]}
    return {"kind": kind, "needs": [], "warnings": warns, "by_symbol": _summarise(lots, names), "lots": len(lots),
            "total_cost": sum(r["cost"] for r in _summarise(lots, names)),
            "replaces": sorted(existing & set(pend["replace_symbols"])), "replace_all": doc is not None}


def _needs(kind: str, needs: list[str], message: str) -> dict:
    return {"kind": kind, "needs": needs, "message": message, "warnings": [], "by_symbol": [], "lots": 0, "total_cost": 0, "replaces": [], "replace_all": False}


KIND_LABELS = {"tradebook": "Trade history", "snapshot": "Holdings list", "etrade": "E*TRADE stock plan", "cas": "Mutual fund statement (CAS)",
               "holdings_yaml": "Engine holdings file", "backup": "App backup", "text": "Typed lots",
               "groww_mf": "Groww mutual funds", "locked": "Protected file"}


@api
def import_preview(payload):
    """Work out what the files are and what they would add. Nothing is saved until import_commit.
    payload: {paths: [..], kind?: auto, password?, ticker?, usd_inr?, approx_date?, sold_qty?, text?}
    If something is missing the result has needs: ["password" | "ticker" | "usd_inr" | "approx_date"] and a message."""
    from . import anyimport as A
    p = _arg(payload)
    _discard_preview()
    paths = [str(x) for x in (p.get("paths") or [])]
    approx = date.fromisoformat(str(p["approx_date"])[:10]) if p.get("approx_date") else None
    usd_inr = float(p["usd_inr"]) if p.get("usd_inr") else None
    if p.get("text"):
        lots, warns = A.parse_text(str(p["text"]), approx or date.today())
        if not lots:
            raise ApiError("empty", warns[0] if warns else "Nothing to import. Write one holding per line, for example: TCS 12 3900 2024-09-16")
        meta = {}
        for l in lots:
            if l.pop("currency", None) == "USD":
                meta[l["symbol"]] = {"currency": "USD"}
                if "qty" in l:
                    l["price"] = round(l["price"] * _fx_on(date.fromisoformat(l["buy_date"]), usd_inr), 4)
        return _preview("text", lots, meta, warns, replace=[])
    if not paths:
        raise ApiError("invalid", "Pick at least one file.")
    if any(A.is_locked_excel(x) for x in paths):
        ask = "This Excel file is password protected. Brokers usually use your PAN in capital letters. It is used once and not saved."
        if not p.get("password"):
            return _needs("locked", ["password"], ask)
        with tempfile.TemporaryDirectory(prefix="statement-") as tmp:
            try:
                paths = [A.unlock_excel(x, str(p["password"]).strip(), Path(tmp) / f"{i}.xlsx")
                         if A.is_locked_excel(x) else x for i, x in enumerate(paths)]
            except ImportError:
                raise ApiError("unsupported", "This phone cannot open the protected file. Save a copy without the password in a spreadsheet app and import that.")
            except ValueError:
                return _needs("locked", ["password"], "That password did not open the file. " + ask)
            return _preview_files(paths, p, approx, usd_inr)
    return _preview_files(paths, p, approx, usd_inr)


def _preview_files(paths, p, approx, usd_inr):
    import pandas as pd
    from . import anyimport as A
    kinds = [p.get("kind") or A.detect(x) for x in paths]
    kind = kinds[0]
    if any(k != kind for k in kinds):
        raise ApiError("mixed", "These files are of different kinds (" + ", ".join(sorted({KIND_LABELS.get(k, k) for k in kinds}))
                       + "). Import one kind at a time.")
    if p.get("source") == "groww_mf" and kind != "groww_mf":
        raise ApiError("unknown_file", "Choose the Groww mutual fund holdings or order history in Excel or CSV. Look for a fund name and units column.")
    if kind == "groww_mf":
        return _preview_groww(paths, p, approx)
    if kind == "unknown":
        cols = []
        try:
            cols = [str(c) for c in A.read_table(paths[0]).columns][:12]
        except Exception:
            pass
        raise ApiError("unknown_file", "Could not tell what this file is. It needs columns for symbol and quantity, plus either "
                       "buy/sell with date and price (a trade history) or an average price (a holdings list)."
                       + (f" Columns found: {', '.join(cols)}." if cols else ""))
    if kind == "tradebook":
        frames, warns = [], []
        for x in paths:
            df, w = A.normalise_trades(A.read_table(x))
            frames.append(df)
            warns += w
        df = pd.concat(frames, ignore_index=True)
        if "trade_id" in df.columns and df["trade_id"].notna().all():
            df = df.drop_duplicates(subset=["trade_id"])
        else:
            df = df.drop_duplicates()
        if "currency" in df.columns and (df["currency"].astype(str).str.upper() == "USD").any() and "usd_inr" not in df.columns and not usd_inr:
            return _needs(kind, ["usd_inr"], "This file has trades in dollars. Enter the USD/INR rate to convert the cost.")
        from .importer import lots_from_tradebook
        with tempfile.NamedTemporaryFile("w", suffix=".csv", delete=False) as t:
            df.to_csv(t.name, index=False)
        try:
            lots, w = lots_from_tradebook(t.name, usd_inr)
        finally:
            os.unlink(t.name)
        warns += w
        if not lots:
            raise ApiError("empty", "No open holdings found in this trade history (everything bought was sold).")
        from .corporate_actions import resulting_asset_metadata
        rm = resulting_asset_metadata()
        meta = {l["symbol"]: dict(rm[l["symbol"]]) for l in lots if l["symbol"] in rm}
        for l in lots:
            if l.pop("currency", None) == "USD":
                meta.setdefault(l["symbol"], {})["currency"] = "USD"
        return _preview(kind, lots, meta, warns)
    if kind == "snapshot":
        if approx is None:
            return _needs(kind, ["approx_date"], "This is a holdings list without purchase dates. Roughly when did you buy most of it? "
                                                 "It only decides long-term versus short-term tax.")
        lots, warns = [], []
        for x in paths:
            try:
                l, w = A.lots_from_snapshot(A.read_table(x), approx, usd_inr)
            except ValueError as exc:
                if str(exc) == "need_usd_inr":
                    return _needs(kind, ["approx_date", "usd_inr"], "Some holdings are in dollars. Enter the USD/INR rate to convert the cost.")
                raise ApiError("unknown_file", str(exc))
            lots += l
            warns += w
        if not lots:
            raise ApiError("empty", "No holdings with a quantity and a cost were found in this file.")
        meta = {}
        for l in lots:
            if l.pop("currency", None) == "USD":
                meta[l["symbol"]] = {"currency": "USD"}
        return _preview(kind, lots, meta, warns)
    if kind == "etrade":
        from .etrade import lots_from_etrade
        from .profile import load_profile
        prof = load_profile()
        ticker = str(p.get("ticker") or (prof.employer_ticker if prof else "") or "").upper()
        if not ticker:
            return _needs(kind, ["ticker"], "This is an E*TRADE stock plan file. Which stock is it, for example MSFT?")
        if usd_inr:
            fx = lambda d: usd_inr
        else:
            try:
                from .etrade import fx_lookup
                fx = fx_lookup()
            except Exception:
                return _needs(kind, ["ticker", "usd_inr"], "Could not fetch USD/INR history. Enter one rate to use for every vest, or try again online.")
        try:
            lots, meta, warns = lots_from_etrade(paths[0], ticker, fx, float(p.get("sold_qty") or 0))
        except ValueError as exc:
            raise ApiError("unknown_file", str(exc).replace("Use the shell's manual entry instead.", "Add the vests by hand instead."))
        warns = [w.replace("add it with add-lot", "add it by hand").replace("with add-lot", "by hand") for w in warns]
        if not lots:
            raise ApiError("empty", "No delivered vests or purchases were found. Check it is the 'Download Expanded' Benefit History file.")
        return _preview(kind, lots, meta, warns, replace=[ticker], profile_ticker=ticker)
    if kind == "cas":
        if not p.get("password"):
            return _needs(kind, ["password"], "This is a mutual fund statement. Enter the password you set when you requested it. It is used once and not saved.")
        from . import mf as M
        try:
            cas = M.read_cas(paths[0], str(p["password"]))
        except ImportError:
            raise ApiError("unsupported", "Reading CAS PDFs is not available in this build. Add the funds by hand under Portfolio.")
        except Exception as exc:
            return _needs(kind, ["password"], f"Could not open the PDF ({type(exc).__name__}). Check the password and try again.")
        lots, meta, warns = M.lots_from_cas(cas)
        warns = [w.replace("with add-mf", "under Portfolio") for w in warns]
        if not lots:
            raise ApiError("empty", "No open mutual fund holdings were found in the statement.")
        return _preview(kind, lots, meta, warns, replace=sorted(meta))
    if kind == "holdings_yaml":
        try:
            doc = yaml.safe_load(Path(paths[0]).read_text()) or {}
            h = load_holdings(paths[0], apply_actions=False)
        except Exception as exc:
            raise ApiError("unknown_file", f"This YAML file is not an engine holdings file ({type(exc).__name__}: {exc}).")
        lots = [l for l in doc.get("lots", [])]
        if not lots and not h.cash_inr:
            raise ApiError("empty", "The holdings file has no lots.")
        return _preview(kind, lots, doc.get("assets") or {}, [], doc=doc)
    if kind == "backup":
        if len(paths) != 1:
            raise ApiError("invalid", "Choose one backup to restore at a time.")
        files = _read_backup(paths[0])
        doc = yaml.safe_load(files.get("holdings.yaml", "")) or {}
        res = _preview(kind, doc.get("lots", []), doc.get("assets") or {}, [], doc=doc, backup=files)
        res["restore_files"] = sorted(files)
        res["restore_sections"] = [label for name, label in BACKUP_SECTIONS.items() if name in files]
        res["kept_sections"] = [label for name, label in BACKUP_SECTIONS.items() if name not in files and _backup_path(name).exists()]
        return res
    raise ApiError("unknown_file", f"Cannot import a file of kind '{kind}'.")


@api
def search_groww_funds(query):
    from .amfi import directory
    return directory().search(str(query).strip())


def _preview_groww(paths, p, approx):
    from . import anyimport as A, groww
    try:
        entries, warnings = groww.read_reports([A.read_table(x) for x in paths])
        estimated = any(e.day is None for e in entries)
        if estimated and not approx:
            return _needs(groww.KIND, ["approx_date"], "This holdings statement omits purchase dates. Choose an approximate date for undated units. For individual SIP dates, use the full order history.")
        if estimated and approx > date.today():
            raise ValueError("Choose a purchase date no later than today.")
        matched, questions = groww.resolve(entries, p)
        if questions:
            result = _needs(groww.KIND, ["fund_matches"], "Choose the exact plan for each fund below. Check both the plan and the payout option.")
            result["matches"] = questions
            return result
        lots, meta, symbols = groww.open_lots(entries, matched, approx)
    except ValueError as exc:
        raise ApiError("invalid", str(exc)) from exc
    if estimated:
        warnings.append(f"Undated units use {approx}. Tax and holding periods are estimates. You can edit each date in your holdings.")
    old = _doc()["lots"]
    existing = {l["symbol"] for l in old if l.get("source") == groww.KIND}
    overlap = sorted({l["symbol"] for l in old if l.get("source") != groww.KIND} & set(meta))
    replaces = sorted(existing.intersection(symbols))
    closed = sorted(set(replaces) - set(meta))
    if not lots and not closed:
        raise ApiError("empty", "The report has no remaining units. Nothing to import.")
    if closed:
        warnings.append("Fully redeemed in this history. The previous Groww units will be removed for " + ", ".join(closed) + ".")
    if overlap:
        warnings.append("You also have units from another source for " + ", ".join(overlap) + ". They will be kept. Cancel if they cover the same units.")
    result = _preview(groww.KIND, lots, meta, warnings, replace=replaces)
    result["estimated"] = estimated
    return result


def _commit_groww(pend):
    """Refresh only previously imported Groww lots for the schemes in the reviewed statement."""
    doc = _doc()
    replace = set(pend["replace_symbols"])
    doc["lots"] = [l for l in doc["lots"] if l.get("source") != "groww_mf" or l["symbol"] not in replace]
    other = {l["symbol"] for l in doc["lots"]}
    assets = doc.setdefault("assets", {})
    for symbol in replace - other:
        assets.pop(symbol, None)
    for symbol, fields in pend["meta"].items():
        if symbol in other:
            fields.pop("broker", None)
            fields.update(assets.get(symbol, {}))
        assets[symbol] = fields
    doc["lots"].extend(pend["lots"])
    _write_doc(doc)


@api
def import_commit(mode="replace_symbols"):
    """Save the last preview. mode: replace_symbols (default: re-importing a symbol does not double count) | append | replace_all"""
    from .profile import Profile, load_profile, merge_lots, save_profile
    if not PENDING.exists():
        raise ApiError("invalid", "Nothing to import. Pick the file again.")
    pend = json.loads(PENDING.read_text())
    kind = pend["kind"]
    if kind == "groww_mf":
        _commit_groww(pend)
    elif kind == "backup":
        _restore_backup(pend["backup"])
    elif pend.get("doc") is not None or mode == "replace_all":
        doc = pend.get("doc") or {"lots": pend["lots"], "cash_inr": _doc().get("cash_inr", 0), "realised_this_fy": _doc().get("realised_this_fy"),
                                  "lrs_remitted_this_fy_inr": _doc().get("lrs_remitted_this_fy_inr", 0)}
        if pend.get("meta") and "assets" not in doc:
            doc["assets"] = pend["meta"]
        _write_doc({**_doc_defaults(), **doc})
    else:
        _ensure_dirs()
        merge_lots(pend["lots"], pend["meta"] or None, replace_symbols=set() if mode == "append" else set(pend["replace_symbols"]))
    if pend.get("profile_ticker"):
        prof = load_profile() or Profile()
        if prof.employer_ticker != pend["profile_ticker"]:
            prof.next_vest_shares = 0.
            prof.next_vest_date = prof.earnings_date = prof.blackout_until = ""
            prof.employer_ticker, prof.has_rsu, prof.employer_broker = pend["profile_ticker"], True, "etrade"
            save_profile(prof)
    PENDING.unlink(missing_ok=True)
    LAST.unlink(missing_ok=True)
    return _status()


def _doc_defaults() -> dict:
    return {"lots": [], "cash_inr": 0, "realised_this_fy": dict(EMPTY_REALISED), "lrs_remitted_this_fy_inr": 0}


def _discard_preview() -> None:
    PENDING.unlink(missing_ok=True)
    (STATE / "restore.zip").unlink(missing_ok=True)  # staged by earlier app versions


@api
def discard_import():
    _discard_preview()
    return True


def _backup_path(name: str) -> Path:
    if name not in BACKUP_SECTIONS:
        raise ValueError("Unknown backup section")
    return APP_STATE if name == "app.json" else CONFIG / name


def _read_backup(path: str) -> dict:
    """Decode and validate every included section before offering the restore."""
    from . import fd
    from .profile import load_other, load_profile, marginal_slab
    files = {}
    name = "archive"
    try:
        with zipfile.ZipFile(path) as archive, tempfile.TemporaryDirectory() as tmp:
            for entry in archive.infolist():
                name = Path(entry.filename).name
                if name not in BACKUP_SECTIONS or entry.is_dir():
                    continue
                if name in files:
                    raise ValueError("duplicate section")
                files[name] = archive.read(entry).decode("utf-8")
                staged = Path(tmp) / name
                staged.write_text(files[name])
                data = json.loads(files[name]) if name == "app.json" else yaml.safe_load(files[name])
                if not isinstance(data, dict):
                    raise ValueError("expected a mapping")
                if name == "holdings.yaml":
                    h = load_holdings(staged, apply_actions=False)
                    register_assets(load_settings(), h)
                elif name == "profile.yaml":
                    profile = load_profile(staged)
                    profile.equity_cap()
                    marginal_slab(profile)
                elif name == "other_assets.yaml":
                    load_other(staged)
                elif name == "fds.yaml":
                    for deposit in fd.load(staged):
                        deposit.value_on(date.today())
                elif data.get("policy") and data["policy"] not in {p["id"] for p in POLICIES}:
                    raise ValueError("unknown strategy")
    except (OSError, RuntimeError, zipfile.BadZipFile, yaml.YAMLError, TypeError, ValueError, KeyError, AttributeError) as exc:
        raise ApiError("invalid", f"The backup could not be read ({BACKUP_SECTIONS.get(name, 'ZIP archive')}). Pick a fresh export.") from exc
    if not files:
        raise ApiError("unknown_file", "This zip contains no Portfolio Engine backup sections.")
    return files


def _rollback_restore() -> None:
    journal = STATE / "restore_rollback.json"
    if journal.exists():
        for name, old in json.loads(journal.read_text()).items():
            path = _backup_path(name)
            if old is None:
                path.unlink(missing_ok=True)
            else:
                _atomic_write(path, old)
        journal.unlink()


def _restore_backup(files: dict) -> None:
    # Undo an interrupted multi-file restore on the next launch. Omitted sections stay as they were.
    _rollback_restore()
    original = {}
    for name in files:
        path = _backup_path(name)
        original[name] = path.read_text() if path.exists() else None
    journal = STATE / "restore_rollback.json"
    _atomic_write(journal, json.dumps(original))
    try:
        for name, content in files.items():
            _atomic_write(_backup_path(name), content)
        _status()
    except Exception:
        _rollback_restore()
        raise
    journal.unlink()


@api
def export_backup(dest):
    """Zip of the personal files (holdings, profile, other assets, deposits, app settings). Returns the path."""
    dest = Path(str(dest))
    dest.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as z:
        for name in PERSONAL:
            if (CONFIG / name).exists():
                z.write(CONFIG / name, f"config/{name}")
        if APP_STATE.exists():
            z.write(APP_STATE, "state/app.json")
    return str(dest)


# ---------------------------------------------------------------- profile, other assets, deposits
def _profile_view(draft=None) -> dict:
    from .profile import INCOME_WHERE, RISK_LEVELS, Profile, emergency_months, load_profile, marginal_slab
    p = load_profile()
    cur = draft or p or Profile()
    has_income = (cur.gross_salary_inr + cur.rsu_perquisite_inr + cur.other_income_inr) > 0
    months, why = emergency_months(cur)
    return {"exists": p is not None, "profile": dict(cur.__dict__), "equity_cap": cur.equity_cap(), "risk_levels": list(RISK_LEVELS),
            "tax_note": marginal_slab(cur)[2] if has_income else None, "emergency_months": months,
            "emergency_note": why.replace(" in the shell's profile command", "").replace("say yes to 'count backups'", "switch on 'Count my backups'"),
            "income_where": INCOME_WHERE}


@api
def profile():
    return _profile_view()


def _profile_draft(payload):
    from .profile import RISK_LEVELS, Profile, load_profile
    p = _arg(payload)
    cur = load_profile() or Profile()
    for k, v in p.items():
        if k not in Profile.__dataclass_fields__ or v is None:
            continue
        default = Profile.__dataclass_fields__[k].default
        if isinstance(default, bool):
            v = bool(v)
        elif isinstance(default, int):
            v = int(float(v))
        elif isinstance(default, float):
            v = max(0.0, float(v))
        else:
            v = str(v).strip()
        setattr(cur, k, v)
    cur.age = max(18, min(100, cur.age))
    cur.horizon_years = max(1, min(60, cur.horizon_years))
    if cur.risk not in RISK_LEVELS:
        cur.risk = "moderate"
    if cur.tax_regime not in ("new", "old"):
        cur.tax_regime = "new"
    if not 1 <= cur.stock_budget_pct <= 15 or not 20 <= cur.stock_stress_pct <= 100:
        raise ApiError("invalid", "Choose a loss budget of 1 to 15% and a decline of 20 to 100%.")
    if not 0 <= cur.next_vest_shares <= 1e8:
        raise ApiError("invalid", "Check the number of shares in the next vest.")
    for key in ("next_vest_date", "earnings_date", "blackout_until"):
        if getattr(cur, key):
            try:
                date.fromisoformat(getattr(cur, key))
            except ValueError as exc:
                raise ApiError("invalid", "Use a calendar date for the employer events.") from exc
    cur.employer_ticker = cur.employer_ticker.upper()
    if cur.has_rsu and cur.employer_ticker and not cur.employer_broker:
        cur.employer_broker = "etrade"
    return cur


@api
def preview_profile(payload):
    return _profile_view(_profile_draft(payload))


@api
def save_profile(payload):
    from .profile import save_profile
    cur = _profile_draft(payload)
    _ensure_dirs()
    save_profile(cur)
    return _profile_view()


_KIND_LABELS = {"epf": "EPF", "ppf": "PPF", "nps": "NPS", "sgb": "Sovereign Gold Bonds", "us_stock_other": "US stocks at another broker",
                "gold_physical": "Physical gold", "cash_savings": "Savings balance"}


def _others_view() -> dict:
    from .profile import KINDS, load_other
    return {"items": [{"index": i, **o.__dict__, "cls": o.asset_class, "liquid": o.liquid,
                       "kind_label": _KIND_LABELS.get(o.kind, o.kind.replace("_", " ").capitalize())} for i, o in enumerate(load_other())],
            "kinds": [{"id": k, "label": _KIND_LABELS.get(k, k.replace("_", " ").capitalize()), "cls": v[0],
                       "where": v[1].replace(" (run: python main.py gold-prices)", ""), "liquid": v[2]} for k, v in KINDS.items()]}


@api
def others():
    return _others_view()


@api
def save_other(payload):
    """payload: {index?: replace this one, kind, name, value_inr, note?}; {index, delete: true} removes."""
    from .profile import KINDS, OtherAsset, load_other, save_other as _save
    p = _arg(payload)
    items = load_other()
    idx = p.get("index")
    if p.get("delete"):
        if idx is not None and 0 <= int(idx) < len(items):
            items.pop(int(idx))
    else:
        kind = p.get("kind") if p.get("kind") in KINDS else "other"
        name = str(p.get("name") or kind.replace("_", " ")).strip()
        val = float(p.get("value_inr") or 0)
        if val < 0:
            raise ApiError("invalid", "The value cannot be negative.")
        item = OtherAsset(kind, name, val, str(p.get("note") or ""))
        if idx is not None and 0 <= int(idx) < len(items):
            items[int(idx)] = item
        else:
            items.append(item)
    _ensure_dirs()
    _save(items)
    return _others_view()


def _fds_view() -> dict:
    from . import fd as F
    s = _settings()
    try:
        from .profile import apply_tax_profile, load_profile
        apply_tax_profile(s, load_profile())
    except Exception:
        pass
    fds = F.load()
    rows = F.summary(fds, s.tax["slab_rate"], s.tax["cess"])
    for i, (f, r) in enumerate(zip(fds, rows)):
        r.update({"index": i, "bank_id": f.bank, "months": f.months, "payout": f.payout, "senior": f.senior})
    return {"items": rows, "banks": [{"id": k, "name": v["name"], "where": v["where"], "penalty_note": v["penalty_note"]} for k, v in F.BANKS.items()],
            "slab_rate": s.tax["slab_rate"]}


@api
def fds():
    return _fds_view()


@api
def save_fd(payload):
    """payload: {index?, bank, principal, rate (percent a year), start, months, payout?, label?, senior?}; {index, delete: true} removes."""
    from . import fd as F
    p = _arg(payload)
    items = F.load()
    idx = p.get("index")
    if p.get("delete"):
        if idx is not None and 0 <= int(idx) < len(items):
            items.pop(int(idx))
    else:
        bank = p.get("bank") if p.get("bank") in F.BANKS else "other"
        principal, rate, months = float(p.get("principal") or 0), float(p.get("rate") or 0), int(float(p.get("months") or 0))
        if principal <= 0 or not 0 < rate <= 20 or not 1 <= months <= 240:
            raise ApiError("invalid", "Enter the amount, a yearly rate in percent (for example 7.25) and the tenure in months.")
        start = date.fromisoformat(str(p.get("start") or date.today())[:10])
        payout = p.get("payout") if p.get("payout") in ("cumulative", "quarterly", "monthly") else "cumulative"
        label = str(p.get("label") or f"{F.BANKS[bank]['name']} {months}m").strip()
        item = F.FD(bank, principal, rate / 100.0, start, months, payout, label, None, bool(p.get("senior")))
        if idx is not None and 0 <= int(idx) < len(items):
            items[int(idx)] = item
        else:
            items.append(item)
    _ensure_dirs()
    F.save(items)
    return _fds_view()


# ---------------------------------------------------------------- settings
def _settings_view() -> dict:
    st = _app_state()
    try:
        s = _settings()
        policy, crash, execution = s.strategy["policy"], bool((s.strategy.get("crash") or {}).get("enabled")), s.timing.get("execution", "secretary")
        window = s.timing.get("window_days")
    except Exception:       # before init() has copied settings.yaml
        policy, crash, execution, window = st.get("policy", "core_xs"), bool(st.get("crash_enabled")), st.get("execution", "secretary"), None
    return {"policy": policy, "crash_enabled": crash, "execution": execution, "window_days": window, "policies": POLICIES}


@api
def settings():
    return _settings_view()


@api
def save_settings(payload):
    p = _arg(payload)
    st = _app_state()
    if p.get("policy") in {x["id"] for x in POLICIES}:
        st["policy"] = p["policy"]
    if "crash_enabled" in p:
        st["crash_enabled"] = bool(p["crash_enabled"])
    if p.get("execution") in ("secretary", "immediate"):
        st["execution"] = p["execution"]
    _save_app_state(st)
    LAST.unlink(missing_ok=True)
    return _settings_view()


# ---------------------------------------------------------------- reports as pages
def md_to_html(md: str) -> str:
    """The small Markdown subset the engine's reports use: headings, tables, lists, bold, code, quotes."""
    import html
    import re

    def inline(t: str) -> str:
        t = html.escape(t, quote=True)
        t = re.sub(r"`([^`]+)`", r"<code>\1</code>", t)
        t = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", t)
        t = re.sub(r"(?<![*\w])\*([^*\n]+)\*(?![*\w])", r"<i>\1</i>", t)
        t = re.sub(r"(?<![_\w])_([^\n]+?)_(?![_\w])", r"<i>\1</i>", t)
        return re.sub(r"\[([^\]]+)\]\((https?://[^)]+)\)", r'<a href="\2">\1</a>', t)

    out, lines, i = [], md.splitlines(), 0
    in_detail = False
    while i < len(lines):
        ln = lines[i]
        if ln.startswith("|") and i + 1 < len(lines) and re.match(r"^\|[\s:|-]+\|?\s*$", lines[i + 1]):
            cells = lambda r: [c.strip() for c in r.strip().strip("|").split("|")]
            out.append('<div class="tw"><table><tr>' + "".join(f"<th>{inline(c)}</th>" for c in cells(ln)) + "</tr>")
            i += 2
            while i < len(lines) and lines[i].startswith("|"):
                out.append("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in cells(lines[i])) + "</tr>")
                i += 1
            out.append("</table></div>")
            continue
        m = re.match(r"^(#{1,4})\s+(.*)$", ln)
        summary = re.fullmatch(r"<details><summary>(.*?)</summary>", ln)
        if summary and not in_detail:
            out.append(f"<details><summary>{inline(summary[1])}</summary>")
            in_detail = True
        elif ln == "</details>" and in_detail:
            out.append("</details>")
            in_detail = False
        elif ln == "---":
            out.append("<hr>")
        elif m:
            out.append(f"<h{len(m.group(1))}>{inline(m.group(2))}</h{len(m.group(1))}>")
        elif re.match(r"^\s*([-*]|\d+\.)\s+", ln):
            tag = "ol" if re.match(r"^\s*\d+\.", ln) else "ul"
            out.append(f"<{tag}>")
            while i < len(lines) and re.match(r"^\s*([-*]|\d+\.)\s+", lines[i]):
                out.append("<li>" + inline(re.sub(r"^\s*([-*]|\d+\.)\s+", "", lines[i])) + "</li>")
                i += 1
            out.append(f"</{tag}>")
            continue
        elif ln.startswith(">"):
            out.append(f"<blockquote>{inline(ln.lstrip('> '))}</blockquote>")
        elif ln.strip():
            out.append(f"<p>{inline(ln)}</p>")
        i += 1
    return "\n".join(out)


def _page(name: str, title: str, md: str, brief: str, demo=False) -> dict:
    from . import reader
    _ensure_dirs()
    out = REPORTS / f"{name}.html"
    if demo:
        brief = '<div class="notice">Simulated prices · example only</div>' + brief
    _atomic_write(out, reader.render(title, brief, md_to_html(md), chapters=name in ("check", "crash")))
    return {"path": str(out), "title": title}


REPORT_KINDS = [
    {"id": "validation", "title": "10-year strategy backtest", "detail": "Compare strategies with buy and hold over a decade and rolling 3-year windows, starting with ₹10 lakh in Nifty. The first run can take several minutes.", "online": True},
    {"id": "asset_classes", "title": "Every asset class compared", "detail": "Equity, debt, small savings, REITs, property, farmland, gold and more, after costs and tax.", "online": False},
    {"id": "check", "title": "Today's check in full", "detail": "The long written version of today's plan with every reason.", "online": True},
    {"id": "crash", "title": "Crash guard and exit drill", "detail": "Early-warning signals and what a fast exit would cost today.", "online": True},
    {"id": "gold", "title": "Gold prices by city", "detail": "City rates compared with the landed import price.", "online": True},
    {"id": "silver", "title": "Silver prices by city", "detail": "City rates compared with the landed import price.", "online": True},
]


@api
def report_kinds():
    return REPORT_KINDS


def _validation_key():
    # The decade comparison starts with fixed capital and uses the shipped model settings.
    return "v1:" + hashlib.sha256((CONFIG / "settings.yaml").read_bytes()).hexdigest()


def _last_validation():
    path = REPORTS / "validation.json"
    if not path.is_file():
        return None
    try:
        from .validate import VARIANTS
        data = json.loads(path.read_text())
        # Previous releases saved this same comparison without a cache key.
        if "cache_key" in data and data["cache_key"] != _validation_key():
            return None
        date.fromisoformat(data["end"])
        date.fromisoformat(data["start"])
        if data["lump"] != 1_000_000 or data["window_years"] != 3 or not data["years"]:
            return None
        for name, *_ in VARIANTS:
            data["full"][name]["cagr_after_tax"]
            data["windows"][name]["win_rate"]
            data["window_detail"][name]
        return data
    except (OSError, ValueError, KeyError, TypeError):
        return None


def _decade_page(result, cached):
    from . import reader, validate
    base = validate.VARIANTS[0][0]
    md = validate.report(result, base).replace(base, "Hold Nifty ETF")
    brief = reader.backtest(result, base, validate.verdicts(result, base))
    page = _page("validation", "Time Machine · 10-year backtest", md, brief)
    return {**page, "end": result["end"], "cached": cached}


@api
def time_machine(refresh=False, listener=None):
    """Open a saved snapshot offline. Only a new run or explicit refresh needs market data."""
    from . import validate
    old = _last_validation()
    if old and not refresh:
        try:
            return _decade_page(old, True)
        except (ValueError, KeyError, TypeError, IndexError):
            log.warning("Incomplete backtest snapshot, rebuilding")
    key = _validation_key()
    progress = listener.update if listener is not None else None
    result = validate.validate(years=10, refresh=bool(refresh), progress=progress,
                               preview=getattr(listener, "sample", None))
    if old and (result["end"] < old["end"] or result["years"] < old["years"] - .1):
        raise ApiError("data", "The price feed returned a shorter history. Your saved result is still available.")
    if progress:
        progress("Preparing the report", 0, 0)
    result["cache_key"] = key
    page = _decade_page(result, False)
    _atomic_write(REPORTS / "validation.json", json.dumps(result, default=str))
    return page


@api
def report(kind, demo=False):
    """Build one written report as a small HTML page. Returns {path, title}."""
    from . import reader
    kind = str(kind)
    if kind == "validation":
        return time_machine.__wrapped__()
    if kind == "asset_classes":
        from . import assetclasses
        u = assetclasses.universe()
        md = assetclasses.universe_report(u).replace("Shortlist at your size", "Example shortlist at ₹17 lakh")
        return _page(kind, "Every asset class compared", md, reader.assets(u))
    if kind in ("gold", "silver"):
        from . import goldprice, realassets
        cfg = realassets.load()
        if kind == "silver":
            df, errors = goldprice.silver_snapshot(list(cfg["gold_prices"]["cities"]))
            return _page(kind, "Silver prices by city", goldprice.silver_report(df, errors, cfg["gold_prices"]["import_duty_pct"]), reader.metals(df, False, errors))
        df, errors = goldprice.snapshot(cfg, None)
        return _page(kind, "Gold prices by city", goldprice.report(cfg, df, errors), reader.metals(df, True, errors))
    if kind == "check":
        from .engine import make_plan
        from .report import live_report
        m, settings, prof, tax_note, h, px, vix, fx, note, usd, warns = _context(bool(demo), False)
        plan = make_plan(px.index[-1], h.lots, h.cash_inr, px, vix, settings, m._fy_realised(h, prof),
                         lrs_used=h.lrs_remitted_this_fy_inr, usd_inr=usd, guard_mem=dict(m.guard_mem_load()))
        missing = sorted(set(plan.positions.loc[~plan.positions.quoted, "symbol"])) if not plan.positions.empty else []
        brief = reader.check(plan, missing, not demo and (date.today() - plan.as_of).days > 7)
        return _page(kind, "Today's check in full", live_report(plan, settings, [], bool(demo), note, px), brief, demo)
    if kind == "crash":
        from . import crash
        m, settings, prof, tax_note, h, px, vix, fx, note, usd, warns = _context(bool(demo), False)
        a = crash.assess(px, vix, settings)
        md = [f"# Crash guard: level {a['level']} ({a['label']})", "", f"As of {px.index[-1].date()}, since {a['since']}.", ""]
        md += [f"- {w}" for w in a["why"]]
        md += ["", "## Signals", ""] + [f"- **{'ON' if f['points'] > 0 else 'off'}** {f['name']}: {f['detail']}" for f in a["families"]]
        drills = []
        for lvl in (2, 3):
            md += ["", f"## Drill: level {lvl} ({crash.LEVELS[lvl]})", ""]
            drills.append(crash.drill(h.lots, h.cash_inr, px, vix, settings, m._fy_realised(h, prof), usd, lvl))
            md += crash.drill_text(drills[-1]).splitlines()
        return _page(kind, "Crash guard and exit drill", "\n".join(md), reader.risk(a, drills, px.index[-1].date()), demo)
    raise ApiError("invalid", f"Unknown report '{kind}'.")
