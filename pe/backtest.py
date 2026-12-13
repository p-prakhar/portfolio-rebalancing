"""Walk-forward backtest that runs the exact live planner day by day, with lots, Indian tax and costs.

Signals use data up to the close of the check day; orders fill at later closes per the
execution mode (never on the signal day itself). Tax for each FY is paid out of the portfolio on the last trading day of
March. At the end we report NAV, tax accrued on gains realised in the current FY, and the
value if everything were sold on the last day ("liquidation value").
"""
from __future__ import annotations

import copy
from dataclasses import dataclass, field
from datetime import date

import numpy as np
import pandas as pd

from . import crash
from .config import Lot, Settings
from .costs import fx_cost, leg_cost
from .engine import Trade, _alpha, make_plan
from .strategy import build_target
from .stopping import secretary_decision, threshold_decision
from .timing import apply_gate
from .tax import BUCKETS, bucket_for, compute_tax, fy_start_year, is_long_term

VARIANTS = [
    # name, policy, execution, harvest
    ("Buy & hold (your current portfolio)", "buy_hold", "immediate", False),
    ("Buy & hold + tax harvesting", "buy_hold", "immediate", True),
    ("Custom: keep holdings, exit on TA+momentum", "custom", "immediate", True),
    ("Dual momentum (Nifty/Gold/Cash)", "dual_momentum", "immediate", True),
    ("Cross-sectional momentum, top 3", "xs_momentum", "immediate", True),
    ("Trend filter + vol targeting", "trend_vol", "immediate", True),
    ("Risk parity (inverse vol)", "risk_parity", "immediate", True),
    ("Defensive asset allocation (canary)", "daa", "immediate", True),
    ("Core-satellite, immediate fills", "core_satellite", "immediate", True),
    ("Core-satellite, secretary-rule fills", "core_satellite", "secretary", True),
    ("Core-satellite, TWAP fills", "core_satellite", "twap", True),
    ("Core-satellite without core overlay", "core_xs", "immediate", True),
    ("Static mix (55 Nifty/20 gold/10 S&P/15 cash)", "static_mix", "immediate", True),
    ("Half Nifty + half risk parity", "rp_blend", "immediate", True),
    # crash guard variants (pe/crash.py): the guard is checked every day, the underlying policy on its usual schedule
    ("Buy & hold + crash guard", "buy_hold+guard", "immediate", True),
    ("Core + momentum + crash guard", "core_xs+guard", "immediate", True),
]


@dataclass
class Leg:
    trade: Trade
    mode: str
    n: int
    observed: list = field(default_factory=list)
    done_frac: float = 0.0
    sigma: float = 0.01
    signal_date: date | None = None


@dataclass
class Book:
    lots: list[Lot]
    cash: float
    fy_realised: dict
    fy: int
    taxes_paid: float = 0.0
    costs_paid: float = 0.0
    turnover: float = 0.0
    log: list = field(default_factory=list)
    guard_mem: dict = field(default_factory=dict)   # crash guard: pre-exit weights of a buy & hold book
    journal: list = field(default_factory=list)    # one entry per day the planner ordered trades: what, and why
    executions: list = field(default_factory=list)  # actual fills and tax debits
    replay_steps: list = field(default_factory=list)


def _sell(book: Book, settings: Settings, t: Trade, frac: float, price: float, day: date, usd_inr):
    convert = not t.kind.startswith("harvest")  # harvest sell+rebuy stays in USD at the broker
    a = settings.assets[t.symbol]
    value = 0.0
    for lot, q in t.lots:
        q = min(q * frac, lot.qty)
        if q <= 0:
            continue
        lt = is_long_term(lot, a.tax_class, day, settings)
        book.fy_realised[bucket_for(a.tax_class, lt)] += q * (price - lot.price)
        lot.qty -= q
        value += q * price
    book.lots = [l for l in book.lots if l.qty > 1e-9]
    c = leg_cost(settings, a, "sell", value, price, usd_inr) + (fx_cost(settings, value) if a.currency == "USD" and convert else 0)
    book.cash += value - c
    book.costs_paid += c
    book.turnover += value
    return value


def _buy(book: Book, settings: Settings, symbol: str, value: float, price: float, day: date, usd_inr, convert=True):
    value = min(value, max(book.cash, 0.0))
    if value <= 1:
        return 0.0
    a = settings.assets[symbol]
    c = leg_cost(settings, a, "buy", value, price, usd_inr) + (fx_cost(settings, value) if a.currency == "USD" and convert else 0)
    book.lots.append(Lot(symbol, (value - c) / price, day, price))
    book.cash -= value
    book.costs_paid += c
    book.turnover += value
    return value


def _nav(book: Book, px_row: pd.Series) -> float:
    def _p(l: Lot) -> float:
        p = px_row.get(l.symbol) if hasattr(px_row, "get") else None
        if p is None or pd.isna(p):
            return float(l.price)
        return float(p)
    return sum(l.qty * _p(l) for l in book.lots) + book.cash


def _check_days(idx: pd.DatetimeIndex, freq: str) -> set[pd.Timestamp]:
    if freq == "daily":
        return set(idx)
    if freq == "annual_mar":
        idx = idx[idx.month == 3]
        periods = idx.year
    else:
        periods = idx.to_period({"monthly": "M", "weekly": "W", "quarterly": "Q"}[freq])
    # Iterating a DatetimeIndex yields Timestamps, the same keys used by the replay loop.
    return set(idx[~periods.duplicated()])


class ValidationMarket:
    """Per-validation memo of market inputs. Every window shares a prefix of the same history.
    Portfolio, fills, taxes, custom targets and guard memory always belong to one simulation.
    """
    def __init__(self, px, fx):
        self.values = dict(zip(px.index, px.ffill().to_dict("records")))
        self.fx = fx.to_dict() if fx is not None else {}
        self.signals = {}
        self.targets = {}
        self.memos = {}
        self.guard_frame = None
        self.guards = {}
        self.levels = {}

    def guard_levels(self, px, vix, settings):
        end = px.index[-1]
        if end not in self.levels:
            frame = crash.level_series(px, vix, settings)
            self.levels[end] = frame["level"].to_dict()
            if self.guard_frame is None:
                # The first simulation is the full history. A later listing can
                # change which proxies qualify, so reuse only for identical inputs.
                self.guard_frame = frame
                self.eligibility = self._eligible(px, settings)
        return self.levels[end]

    @staticmethod
    def _eligible(px, settings):
        return ([s for s in crash.cfg(settings)["proxy"] if s in px and px[s].count() > 260],
                "HYG" in px and "IEF" in px and px["HYG"].count() > 150)

    def inputs(self, px, vix, settings, policy, held, memory):
        ts = px.index[-1]
        if ts not in self.signals:
            self.signals[ts] = (_alpha(px, settings), px.pct_change(fill_method=None).iloc[-126:].std() * np.sqrt(252))
        memo = self.memos.setdefault(ts, {})
        base = policy.removesuffix("+guard")
        if base in {"buy_hold", "core_satellite", "core_xs", "static_mix", "dual_momentum", "xs_momentum",
                    "trend_vol", "risk_parity", "rp_blend", "daa"}:
            if (ts, base) not in self.targets:
                self.targets[ts, base] = build_target(px, vix, settings, base, memo=memo)
            target = self.targets[ts, base]
        else:
            target = build_target(px, vix, settings, base, held, memo=memo)
        if base != policy:
            if ts not in self.guards:
                if self._eligible(px, settings) == self.eligibility:
                    # Validation consumes only the level and reasons used by apply_guard.
                    self.guards[ts] = crash.guard_decision(self.guard_frame.loc[ts], settings)
                else:
                    self.guards[ts] = crash.assess(px, vix, settings)
            # apply_guard mutates the target and the book's own memory.
            target = crash.apply_guard(copy.deepcopy(target), self.guards[ts], px, settings, held, memory)
        return target, *self.signals[ts]


def run_variant(name, policy, execution, harvest, init_lots, px, vix, settings: Settings, start, fx=None,
                opts: dict | None = None, *, initial_cash: float = 0.0, capture_steps: bool = False, market=None):
    """`opts` (optional) changes the timing rules for this variant: check (frequency), gate (name), gate_args, window_days, ltcg_wait_max_days."""
    opts = opts or {}
    if any(k in opts for k in ("check", "window_days", "ltcg_wait_max_days")):
        settings = copy.deepcopy(settings)
        settings.raw["timing"].update({"check_frequency": opts.get("check", settings.timing["check_frequency"]),
                                       "window_days": opts.get("window_days", settings.timing["window_days"]),
                                       "ltcg_wait_max_days": opts.get("ltcg_wait_max_days", settings.timing["ltcg_wait_max_days"])})
    idx = px.index[px.index >= start]
    # Valuation carries the last known price over a gap (causal). Marking a holding at what was paid whenever a price is
    # missing would freeze it and then jump when prices return. Fills still need a real price on the day (see below).
    val = None if market else px.ffill()
    tm = settings.timing
    checks = _check_days(idx, tm["check_frequency"])
    guarded = policy.endswith("+guard")
    if guarded:
        glevel = market.guard_levels(px, vix, settings) if market else crash.level_series(px, vix, settings)["level"]
    acted_level = 0
    book = Book(copy.deepcopy(init_lots), initial_cash, {b: 0.0 for b in BUCKETS}, fy_start_year(idx[0].date()))
    pending: list[Leg] = []
    navs = []

    def step(day: date, text: str) -> None:
        if capture_steps:
            book.replay_steps.append((str(day), text))

    for i, ts in enumerate(idx):
        day = ts.date()
        row = px.loc[ts] if pending else None
        prices = market.values[ts] if market else val.loc[ts]
        if market:
            usd_inr = market.fx.get(ts)
        else:
            usd_inr = float(fx.loc[ts]) if fx is not None and ts in fx.index else None
        # FY rollover: pay last FY's tax at the first trading day of the new FY
        fy = fy_start_year(day)
        if fy != book.fy:
            res = compute_tax(book.fy_realised, settings)
            book.cash -= res.tax
            book.taxes_paid += res.tax
            if res.tax > 0:
                reason = f"Paid Rs {res.tax:,.0f} for FY{book.fy}-{(book.fy + 1) % 100:02d}"
                book.log.append((day, "TAX", reason))
                book.executions.append({"date": str(day), "type": "tax", "value": res.tax, "why": reason})
            book.fy_realised = {b: 0.0 for b in BUCKETS}
            book.fy_realised["eq_st"] -= res.carry_forward_st_loss
            book.fy_realised["oth_lt"] -= res.carry_forward_lt_loss
            book.fy = fy
        # work pending legs (sells first so buys can be funded)
        for leg in sorted(pending, key=lambda l: l.trade.side != "sell"):
            t = leg.trade
            p = float(row.get(t.symbol, np.nan))
            if not np.isfinite(p) or p <= 0:
                step(day, f"Wait to {t.side} {t.symbol}: no closing price today.")
                continue
            timing_why = "Execute at the next available close."
            if leg.mode in ("secretary", "threshold"):
                leg.observed.append(p)
                funded = t.side == "sell" or not any(l.trade.side == "sell" and l.done_frac < 1 for l in pending)
                if leg.mode == "secretary":
                    dec, timing_why = secretary_decision(leg.observed, leg.n, t.side)
                else:
                    dec, timing_why = threshold_decision(leg.observed, leg.n, t.side, leg.sigma, opts.get("z", 0.5))
                if not funded and dec == "execute":
                    timing_why = "Waiting for sell proceeds."
                if (dec != "execute" or not funded) and len(leg.observed) < leg.n + 5:
                    step(day, f"Wait to {t.side} {t.symbol}: {timing_why}")
                    continue
                if len(leg.observed) >= leg.n + 5 and not funded:
                    timing_why = "The extra funding wait ended, so use the available cash."
                frac = 1 - leg.done_frac
            elif leg.mode == "twap":
                frac = min(1 / leg.n, 1 - leg.done_frac)
                timing_why = f"Fill the next slice of the order over {leg.n} sessions."
            else:
                frac = 1 - leg.done_frac
            costs_before = book.costs_paid
            cash_before = book.cash
            if t.side == "sell":
                if leg.mode == "twap":
                    value = _sell_twap(book, settings, t, leg, p, day, usd_inr)
                else:
                    value = _sell(book, settings, t, 1.0, p, day, usd_inr)
            else:
                value = _buy(book, settings, t.symbol, t.value * frac, p, day, usd_inr, not t.kind.startswith("harvest"))
            leg.done_frac += frac
            if value > 0:
                book.log.append((day, t.side.upper(), f"{t.symbol} {value / t.value:.0%} of Rs {t.value:,.0f} @ {p:,.2f} [{t.kind}]"))
                book.executions.append({
                    "date": str(day), "type": t.side, "symbol": t.symbol, "kind": t.kind,
                    "signal_date": str(leg.signal_date), "value": value, "price": p,
                    "fees": book.costs_paid - costs_before, "cash_change": book.cash - cash_before, "why": timing_why,
                })
            else:
                reason = "no available funding" if t.side == "buy" else "no units available to sell"
                step(day, f"Skip {t.side} {t.symbol}: {reason}.")
        pending = [l for l in pending if l.done_frac < 1 - 1e-9]
        # new decisions (only when nothing is still executing)
        # a change in the guard level triggers a check on any day: a crash does not wait for the monthly review
        guard_trigger = guarded and int(glevel[ts]) != acted_level
        if (ts in checks or guard_trigger) and pending:
            step(day, "Defer the strategy review while earlier orders are still open.")
        if (ts in checks or guard_trigger) and not pending and i < len(idx) - 1:
            if guarded:
                acted_level = int(glevel[ts])
            hist = px.loc[:ts]
            plan = make_plan(ts, book.lots, book.cash, hist, vix.loc[:ts] if vix is not None else None, settings,
                             book.fy_realised, policy, harvest, usd_inr=usd_inr, guard_mem=book.guard_mem, market=market)
            if opts.get("gate"):
                kept, gate_why = apply_gate(plan, book, opts["gate"], opts.get("gate_args", {}), settings)
                if gate_why:
                    book.log.append((day, "HOLD", gate_why))
                plan.trades = kept
            for t in plan.trades:
                immediate = execution == "immediate" or t.kind.startswith("harvest") or \
                    (t.kind == "risk_exit" and tm["regime_override_secretary"])
                sig = float(hist[t.symbol].pct_change().iloc[-60:].std()) if execution == "threshold" and t.symbol in hist and t.symbol != "CASH" else 0.01
                pending.append(Leg(t, "immediate" if immediate else execution, 1 if immediate else tm["window_days"],
                                   sigma=sig if sig == sig else 0.01, signal_date=day))
                book.log.append((day, "PLAN", f"{t.side} {t.symbol} Rs {t.value:,.0f} [{t.kind}] - {t.why[0] if t.why else ''}"))
            if plan.trades:
                reg = plan.target.regime or {}
                tw = plan.target.weights or {}
                book.journal.append({
                    "date": str(day), "nav": round(_nav(book, prices)), "regime": reg.get("label", ""),
                    "regime_why": " ".join(reg.get("why", [])), "target": {k: round(v, 4) for k, v in sorted(tw.items(), key=lambda kv: -kv[1]) if v > 0.004},
                    "strategy_why": [w for w in plan.target.why[1:]][:4],
                    "trades": [{"side": t.side, "symbol": t.symbol, "value": round(t.value), "kind": t.kind, "tax": round(t.tax_now), "cost": round(t.cost),
                                "why": t.why[:3]} for t in plan.trades]})
            elif not plan.deferred and not plan.blocked:
                step(day, "Review the portfolio and hold. No orders were proposed.")
            for b in plan.blocked:
                book.log.append((day, "HOLD", b))
            for d in plan.deferred:
                book.log.append((day, "WAIT", d))
        navs.append(_nav(book, prices))
    for leg in pending:
        step(day, f"Order still open at the end of the replay: {leg.trade.side} {leg.trade.symbol}.")
    nav = pd.Series(navs, index=idx, name=name)
    last = market.values[idx[-1]] if market else val.loc[idx[-1]]
    accrued = compute_tax(book.fy_realised, settings).tax
    unreal = {b: 0.0 for b in BUCKETS}
    for l in book.lots:
        a = settings.assets[l.symbol]
        p_last = last.get(l.symbol) if hasattr(last, "get") else None
        p_val = float(l.price) if (p_last is None or pd.isna(p_last)) else float(p_last)
        unreal[bucket_for(a.tax_class, is_long_term(l, a.tax_class, idx[-1].date(), settings))] += l.qty * (p_val - l.price)
    liq_tax = compute_tax({b: book.fy_realised[b] + unreal[b] for b in BUCKETS}, settings).tax
    return nav, book, accrued, liq_tax


def _sell_twap(book, settings, t, leg, p, day, usd_inr):
    t2 = copy.copy(t)
    t2.lots = [(l, q * (1 / leg.n)) for l, q in t.lots]
    return _sell(book, settings, t2, 1.0, p, day, usd_inr)


def metrics(nav: pd.Series, book: Book, accrued: float, liq_tax: float, cash_rate: float) -> dict:
    r = nav.pct_change().dropna()
    years = (nav.index[-1] - nav.index[0]).days / 365.25
    total = nav.iloc[-1] / nav.iloc[0] - 1
    vol = r.std() * np.sqrt(252)
    dd = (nav / nav.cummax() - 1).min()
    sharpe = ((1 + total) ** (1 / years) - 1 - cash_rate) / vol if vol > 0 else np.nan
    after_keep = nav.iloc[-1] - accrued
    after_liq = nav.iloc[-1] - liq_tax
    return {"start_value": nav.iloc[0], "end_value": nav.iloc[-1], "return": total,
            "after_tax_return_keep": after_keep / nav.iloc[0] - 1,
            "after_tax_return_liquidated": after_liq / nav.iloc[0] - 1,
            "volatility": vol, "max_drawdown": dd, "sharpe": sharpe,
            "taxes_paid": book.taxes_paid, "tax_accrued": accrued, "tax_if_liquidated": liq_tax,
            "costs": book.costs_paid, "turnover_x": book.turnover / nav.iloc[0]}


def compare_variants(init_lots, px, vix, settings: Settings, start, fx=None, variants=VARIANTS, *,
                     initial_cash: float = 0.0, capture_steps: bool = False, market=None, on_variant=None):
    curves, rows, books = [], [], {}
    for i, (name, policy, ex, hv, *rest) in enumerate(variants):
        nav, book, accrued, liq = run_variant(name, policy, ex, hv, init_lots, px, vix, settings, start, fx,
                                             rest[0] if rest else None, initial_cash=initial_cash, capture_steps=capture_steps, market=market)
        curves.append(nav)
        m = metrics(nav, book, accrued, liq, settings["cash"]["rate"])
        m["strategy"] = name
        rows.append(m)
        books[name] = book
        if on_variant:
            on_variant(i + 1, m)
    return pd.concat(curves, axis=1), pd.DataFrame(rows).set_index("strategy"), books


def run_all(init_lots, px, vix, settings: Settings, start, fx=None, variants=VARIANTS, *, initial_cash: float = 0.0,
            market=None, on_variant=None):
    curves, table, books = compare_variants(init_lots, px, vix, settings, start, fx, variants, initial_cash=initial_cash,
                                           market=market, on_variant=on_variant)
    return curves, table, {name: book.log for name, book in books.items()}
