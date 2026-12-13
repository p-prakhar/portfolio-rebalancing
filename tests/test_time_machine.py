"""Regression checks for the phone's isolated decade comparison, with fictional prices only."""
import json
from pathlib import Path
from unittest.mock import patch

import pandas as pd
import numpy as np

from pe import mobile, validate
from pe.backtest import VARIANTS, ValidationMarket
from pe.config import load_settings
from pe.data import synthetic_prices
from pe.stats import block_bootstrap, bootstrap_daily


def test_memo_uses_market_inputs_only():
    s = load_settings()
    px, vix = synthetic_prices(s)
    fx = pd.Series(83., index=px.index)
    market = ValidationMarket(px, fx)
    variants = [VARIANTS[i] for i in (0, 2, 8, 10, 11, 14, 15)]
    for a, b in [(320, 413), (342, 408)]:
        args = (s, px, vix, fx, px.index[a], px.index[b], 1_000_000, variants)
        ref = validate.run_window(*args)
        fast = validate.run_window(*args, market=market)
        pd.testing.assert_frame_equal(ref[0], fast[0])
        pd.testing.assert_frame_equal(ref[1], fast[1])
        assert fast[2] == ref[2]


def test_bootstrap_batches_match_seeded_resamples():
    x = np.random.default_rng(1).normal(size=312)
    ann = block_bootstrap(x, 135, 63, np.random.default_rng(7)).mean(axis=1) * 252
    b = bootstrap_daily(x, 135)
    assert b["lo"] == np.percentile(ann, 5)
    assert b["hi"] == np.percentile(ann, 95)
    assert b["p_positive"] == (ann > 0).mean()


def test_saved_results_reopen_offline_and_survive_failure(tmp_path):
    s = load_settings()
    px, vix = synthetic_prices(s, start="2021-12-01")
    data = (s, px, vix, pd.DataFrame(index=px.index))
    real = validate.validate
    steps, samples = [], []

    class Listener:
        def update(self, stage, done, total):
            steps.append((stage, done, total))

        def sample(self, name, annual, fall):
            samples.append((name, annual, fall))

    def simulate(**kwargs):
        return real(years=3, data=data, variants=VARIANTS[:2],
                                 progress=kwargs["progress"], preview=kwargs["preview"])

    with patch.object(mobile, "REPORTS", tmp_path), patch.object(validate, "VARIANTS", VARIANTS[:2]), \
            patch.object(validate, "validate", side_effect=simulate) as run:
        (tmp_path / "validation.json").write_text("{")
        first = json.loads(mobile.time_machine(False, Listener()))["data"]
        result = json.loads((tmp_path / "validation.json").read_text())
        assert not first["cached"] and first["end"] == result["end"]
        assert samples[0][1] == result["full"][VARIANTS[0][0]]["cagr_after_tax"]
        assert len(samples) == 2 and any(d == t == 2 for _, d, t in steps)
        saved = Path(first["path"]).read_bytes()
        run.side_effect = RuntimeError("offline")
        assert json.loads(mobile.time_machine())["data"]["cached"]
        assert run.call_count == 1
        assert not json.loads(mobile.time_machine(True))["ok"]
        assert Path(first["path"]).read_bytes() == saved
        assert json.loads(mobile.time_machine())["data"]["cached"]
        with patch.object(mobile, "_validation_key", return_value="changed"):
            assert mobile._last_validation() is None


def test_armour_preview_is_read_only(tmp_path):
    with patch.object(mobile, "CONFIG", tmp_path), patch("pe.profile.load_profile", return_value=None), \
            patch("pe.profile.save_profile") as save:
        raw = mobile.preview_profile({"age": 40, "risk": "moderate", "monthly_expenses_inr": 12000,
                                      "health_cover_inr": 700000, "count_backups": True})
        draft = json.loads(raw)["data"]
        assert draft["equity_cap"] == .7 and draft["emergency_months"] == 5
        save.assert_not_called()
        assert not list(tmp_path.iterdir())
