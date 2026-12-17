"""Fictional issuers only. Exercise the same snapshots as the offline phone bridge."""
import json
import unittest
from datetime import date
from unittest.mock import patch

import pandas as pd

from pe import mobile, site
from pe.concentration import review, scenario
from pe.config import Holdings, Lot, load_settings, register_assets
from pe.data import synthetic_prices
from pe.engine import Trade, make_plan
from pe.profile import OtherAsset, Profile, apply_broker_rules
from pe.strategy import build_target


class TestConcentration(unittest.TestCase):
    def setUp(self):
        self.s = load_settings()
        self.s.strategy["policy"] = "buy_hold"
        self.s.strategy["crash"]["enabled"] = False
        self.prof = Profile(employer_ticker="COMET", employer_broker="etrade", has_rsu=True,
                            monthly_expenses_inr=1000)
        self.lots = [Lot("COMET", 4, date(2025, 8, 1), 600), Lot("COMET", 6, date(2026, 4, 2), 300),
                     Lot("MOON", 4, date(2025, 4, 3), 300), Lot("SPY", 10, date(2024, 1, 1), 300)]
        h = Holdings(self.lots, meta={"COMET": {"currency": "USD"}, "MOON": {"currency": "USD"},
                                      "DUST": {"currency": "USD", "instrument": "fund"}})
        register_assets(self.s, h)
        apply_broker_rules(self.s, self.prof)
        self.px, self.vix = synthetic_prices(self.s, start="2024-09-10", end="2026-10-15")
        self.px["COMET"], self.px["MOON"], self.px["SPY"] = 500., 250., 400.

    def plan(self, fx=85):
        return make_plan(self.px.index[-1], self.lots, 0, self.px, self.vix, self.s, usd_inr=fx)

    def test_hold_still_reviews_employer_lots_and_joint_risk(self):
        plan = self.plan()
        data = site.build(plan, self.s, [], self.px, None, self.prof,
                          [OtherAsset("cash_savings", "Buffer", 10000)], None, "demo", 85)
        self.assertEqual(data["verdict"]["call"], "HOLD")
        risk = data["concentration"]
        self.assertEqual([r["symbol"] for r in risk["rows"]], ["COMET", "MOON"])
        stock = risk["rows"][0]
        self.assertTrue(stock["employer"])
        self.assertEqual((stock["qty"], stock["weight"], stock["household"]), (10, .5, .25))
        self.assertEqual(risk["reserve_months"], 10.)
        self.assertEqual(stock["case"]["parts"][0]["keep"], 2)
        self.assertAlmostEqual(stock["case"]["change"], -1500)
        self.assertAlmostEqual(stock["case"]["after"], -300)
        self.assertEqual(stock["lots"][0]["saving"], 0)
        self.assertGreater(stock["lots"][1]["saving"], 0)
        self.assertEqual(stock["lots"][1]["lt_date"], "2028-04-03")
        self.assertAlmostEqual(risk["joint"]["weight"], .6)
        self.assertTrue(risk["joint"]["breach"])
        self.assertIsNone(stock.get("beta"))
        json.dumps(site._clean(risk), allow_nan=False)
        self.assertEqual(plan.trades, [])

    def test_net_vest_and_fx_compound_without_changing_lots(self):
        risk = review(self.plan(), self.s, self.px, self.prof, [])
        args = dict(nav=10000, positions=risk["rows"], move=-.5, second=.1, fx=-.1, vest=2)
        changed = json.loads(mobile.stock_scenario(json.dumps(args)))["data"]
        self.assertAlmostEqual(changed["change"], 6000 * -.55 + 1000 * -.01)
        self.assertEqual(changed["total"], 11000)
        self.assertEqual(risk["rows"][0]["qty"], 10)
        args["positions"][1]["usd"] = False
        self.assertAlmostEqual(scenario(**args)["change"], -3200)
        self.assertFalse(json.loads(mobile.stock_scenario(dict(args, vest=-1)))["ok"])
        self.assertFalse(json.loads(mobile.stock_scenario(dict(args, fx=float("inf"))))["ok"])

    def test_large_past_drop_tightens_budget_and_lost_feed_disables_sizing(self):
        self.px.loc[self.px.index[-30], "COMET"] = 125.
        row = review(self.plan(), self.s, self.px, self.prof, [])["rows"][0]
        self.assertAlmostEqual(row["case"]["cap"], .05/.75)
        self.assertGreater(row["vol60"], 0)
        self.assertEqual(row["vol20"], 0)
        for review_data in (review(self.plan(None), self.s, self.px, self.prof, []),
                            review(self.plan(), self.s, self.px, self.prof, [], "Prices are stale.")):
            self.assertNotIn("case", review_data["rows"][0])
            self.assertNotIn("joint", review_data)
        self.px.loc[self.px.index[-1], "COMET"] = float("nan")
        data = site.build(self.plan(), self.s, [], self.px, None, self.prof, [], None, "demo", 85)
        self.assertNotIn("case", data["concentration"]["rows"][0])
        self.assertEqual(data["verdict"]["basis"], "prices")

    def test_upcoming_vest_and_tax_comparison_do_not_use_future_prices(self):
        self.prof.next_vest_date = "2026-12-12"
        self.prof.next_vest_shares = 6
        self.px.loc["2025-02-01":"2025-03-01", "COMET"] = 650.
        plan = self.plan()
        row = review(plan, self.s, self.px, self.prof, [])["rows"][0]
        self.assertAlmostEqual(row["vest_case"]["weight"], 8000/13000)
        self.assertGreater(row["case"]["staged_risk"], row["case"]["budget"])
        self.assertLess(row["case"]["staged_risk"], row["case"]["risk"])
        self.assertGreater(row["lots"][1]["wait_fall"], row["lots"][1]["break_even"])
        extended = self.px.copy()
        extended.loc[pd.Timestamp("2026-10-16")] = .01
        again = review(plan, self.s, extended, self.prof, [])["rows"][0]
        self.assertEqual(row, again)
        self.prof.next_vest_date = str(plan.as_of)
        self.assertNotIn("vest_case", review(plan, self.s, extended, self.prof, [])["rows"][0])

    def test_short_history_cap_keeps_funds_out(self):
        weights = {"COMET": .34, "DUST": .33, "SMH": .33}
        target = build_target(self.px.tail(8), self.vix.tail(8), self.s, "custom", weights)
        self.assertEqual(target.weights["COMET"], self.s.strategy["custom"]["max_single_stock"])
        self.assertEqual(target.weights["DUST"], .33)
        self.assertEqual(target.weights["SMH"], .33)
        self.assertAlmostEqual(sum(target.weights.values()), 1)
        self.assertEqual(target.review["COMET"]["verdict"], "trim")
        self.px.loc[self.px.index[:-8], "COMET"] = float("nan")
        row = review(self.plan(), self.s, self.px, self.prof, [])["rows"][0]
        self.assertIsNone(row["vol20"])
        self.assertIsNone(row["replay"])
        self.assertTrue(row["case"]["breach"])

    def test_replay_conserves_value_and_waits_for_next_close(self):
        first = self.px.index[self.px.index.searchsorted(pd.Timestamp("2026-02-01"))]
        self.px.loc["2026-01", "COMET"] = 600.
        self.px.loc[first, "COMET"] = 550.
        r = review(self.plan(), self.s, self.px, self.prof, [])
        paths = {p["key"]: p for p in r["rows"][0]["replay"]["paths"]}
        self.assertEqual(len(paths), 6)
        self.assertEqual(paths["rally"]["events"][0]["day"], str(first.date()))
        self.assertAlmostEqual(paths["rally"]["change"], .04)
        self.assertAlmostEqual(paths["start"]["change"], 0)
        self.assertEqual(len(paths["stage"]["events"]), 4)
        self.assertAlmostEqual(sum(event["fraction"] for event in paths["stage"]["events"]), .8)
        for p in r["joint_replay"]["paths"]:
            self.assertEqual(p["values"][0], 100)
            self.assertAlmostEqual(p["values"][-1], 100 * (1 + p["change"]), places=3)

    def test_restricted_trade_skips_even_immediate_risk_exit(self):
        plan = self.plan()
        plan.trades = [Trade("COMET", "sell", 500, 500, 1, "risk_exit"), Trade("SPY", "buy", 400, 400, 1, "rebalance")]
        lines = mobile._plan_timing(plan, self.px, self.s)
        self.assertIn("pre-clearance", lines[0])
        self.assertNotIn("next session", " ".join(lines))
        with patch("main.STATE") as state:
            from main import timing_step
            self.assertEqual(timing_step(plan, self.px, self.s), lines)
            state.write_text.assert_not_called()

    def test_profile_roundtrip_and_joint_boundary(self):
        with patch("pe.profile.load_profile", return_value=None):
            p = mobile._profile_draft({"stock_budget_pct": 4, "stock_stress_pct": 60,
                                       "next_vest_date": "2028-02-29", "next_vest_shares": 1.5})
            self.assertEqual((p.stock_budget_pct, p.stock_stress_pct, p.next_vest_shares), (4, 60, 1.5))
            self.assertFalse(json.loads(mobile.preview_profile({"stock_budget_pct": 0}))["ok"])
            self.assertFalse(json.loads(mobile.preview_profile({"earnings_date": "bad"}))["ok"])
        row = dict(symbol="SUN", price=10., qty=8, employer=False, usd=False)
        self.assertFalse(scenario(1000, [row])["breach"])
        self.assertTrue(scenario(1000, [row, dict(row, symbol="STAR")])["breach"])
