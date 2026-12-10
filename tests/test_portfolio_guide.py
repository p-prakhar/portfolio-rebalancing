"""Decision and funding regressions on fictional portfolios."""
from datetime import date

import numpy as np
import pandas as pd
import pytest

from pe.config import Lot, load_settings
from pe.data import synthetic_prices
from pe.engine import Trade, _allocate_buys, make_plan
from pe.site import POLICY_VARIANT, _verdict, build


def test_limited_cash_goes_to_the_largest_gaps_first():
    gaps = {"A": 60_000, "B": 40_000}
    assert _allocate_buys(gaps, 20_000, 0) == {"A": 20_000}
    assert _allocate_buys(gaps, 35_000, 0) == {"A": 27_500, "B": 7_500}
    assert _allocate_buys(gaps, 35_000, 8_000) == {"A": 35_000}
    assert _allocate_buys(gaps, 110_000, 0) == gaps
    assert _allocate_buys(gaps, -100, 0) == {}
    assert _allocate_buys(gaps, 80, 100) == {}


def test_cash_allocation_never_overspends_and_reduces_drift_vs_pro_rata():
    rng = np.random.default_rng(211)
    for _ in range(250):
        gaps = {str(k): float(v) for k, v in enumerate(rng.uniform(1, 1000, size=8))}
        budget = rng.uniform(0, sum(gaps.values()))
        orders = _allocate_buys(gaps, budget, 0)
        assert sum(orders.values()) == pytest.approx(budget)
        assert all(0 < v <= gaps[s] for s, v in orders.items())
        scale = budget / sum(gaps.values())
        residual = sum((v - orders.get(s, 0)) ** 2 for s, v in gaps.items())
        assert residual <= sum((v * (1 - scale)) ** 2 for v in gaps.values()) + 1e-8


def test_cash_decision_is_independent_of_the_one_year_replay():
    settings = load_settings()
    settings.strategy["policy"] = "static_mix"
    px, vix = synthetic_prices(settings)
    plan = make_plan(px.index[-1], [], 300_000, px, vix, settings)
    quick = _verdict(plan, settings, None, None)
    assert (quick["basis"], quick["call"]) == ("cash", "REBALANCE")
    assert not any(t.side == "sell" for t in plan.trades)
    assert sum(t.value + t.cost for t in plan.trades) <= 300_000.01
    for delta in (-0.20, 0.20):
        history = pd.DataFrame({"after_tax_return_liquidated": [0.05, 0.05 + delta]},
                               index=["Hold", POLICY_VARIANT["static_mix"]])
        full = _verdict(plan, settings, history, None)
        assert full["delta"] == pytest.approx(delta)
        assert (full["basis"], full["call"]) == (quick["basis"], quick["call"])


def test_missing_price_keeps_cost_visible_and_pauses_order_guidance():
    settings = load_settings()
    px, vix = synthetic_prices(settings)
    lots = [Lot("GOLDBEES", 50, date(2023, 8, 1), 80)]
    px["GOLDBEES"] = np.nan
    plan = make_plan(px.index[-1], lots, 20_000, px, vix, settings)
    data = build(plan, settings, ["place trade"], px, None, None, [], None, "test", None)
    assert plan.nav == 24_000
    assert data["verdict"]["basis"] == "prices" and data["verdict"]["call"] == "HOLD"
    assert "GOLDBEES" in data["verdict"]["reasons"][0]
    assert data["timing"] == [] and all("symbol" not in s for s in data["steps"])


def test_optional_tax_harvest_does_not_change_the_defensive_cost_decision():
    settings = load_settings()
    px, vix = synthetic_prices(settings)
    plan = make_plan(px.index[-1], [], 100_000, px, vix, settings)
    sale = Trade("NIFTYBEES", "sell", 80_000, 100, 800, "risk_exit", cost=200, tax_now=3000)
    harvest = Trade("GOLDBEES", "sell", 12_000, 100, 120, "harvest_loss", cost=20, tax_now=-1600)
    plan.trades = [sale, harvest]
    plan.tax_after, plan.tax_before = 1400, 0
    verdict = _verdict(plan, settings, None, None)
    assert (verdict["basis"], verdict["tax"], verdict["cost"], verdict["n_harvest"]) == ("friction", 3000, 200, 1)
    plan.trades = [sale]
    assert _verdict(plan, settings, None, None)["basis"] == "friction"
