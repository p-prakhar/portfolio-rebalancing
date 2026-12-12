"""The Android app's JSON bridge (pe/mobile.py), run the way the phone runs it: a fresh interpreter with PE_HOME set.

Synthetic prices only (demo=True), made-up holdings, no network.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import textwrap
from pathlib import Path

import pytest

REPO = Path(__file__).resolve().parent.parent
SHIPPED = ("settings.yaml", "asset_classes.yaml", "real_assets.yaml", "corporate_actions.yaml", "holdings.example.yaml")


@pytest.fixture()
def home(tmp_path):
    (tmp_path / "config").mkdir()
    for n in SHIPPED:
        shutil.copyfile(REPO / "config" / n, tmp_path / "config" / n)
    return tmp_path


def call(home, code: str):
    """Run `code` (which must assign `out`, the JSON string from a bridge call) in a fresh interpreter."""
    env = {**os.environ, "PE_HOME": str(home), "PE_PRICE_SOURCE": "lite", "PYTHONPATH": str(REPO)}
    script = "import json\nfrom pe import mobile as M\n" + textwrap.dedent(code) + "\nprint('\\n@@' + out)"
    r = subprocess.run([sys.executable, "-c", script], env=env, capture_output=True, text=True, cwd=str(home))
    assert r.returncode == 0, r.stderr[-2000:]
    return json.loads(r.stdout.rsplit("\n@@", 1)[1])


def ok(res):
    assert res["ok"], res
    return res["data"]


def test_starter_then_check_and_trade(home):
    st = ok(call(home, "out = M.init()"))
    assert not st["has_holdings"] and st["settings"]["policy"]
    res = call(home, "out = M.check(False, True)")
    assert not res["ok"] and res["kind"] == "no_holdings"
    st = ok(call(home, "out = M.apply_starter(json.dumps({'id': 'india_mix', 'amount_inr': 1000000, 'buy_date': '2024-08-14'}))"))
    assert st["has_holdings"] and st["symbols"] == ["GOLDBEES", "JUNIORBEES", "NIFTYBEES"]
    d = ok(call(home, "out = M.check(False, True)"))
    assert d["verdict"]["call"] in ("HOLD", "REBALANCE")
    assert abs(d["nav"] - sum(r["cur_value"] for r in d["execution_blotter"])) < 0.02 * d["nav"]
    assert all("python main.py" not in s["detail"] for s in d["steps"])
    assert d["demo"] is True and d["backtest"] is None


def test_full_report_replays_cash_only_portfolio(home):
    result = ok(call(home, """
        import main
        from pe.data import synthetic_prices

        def load_recent_prices(settings, demo, refresh):
            px, vix = synthetic_prices(settings)
            return px.tail(300), vix.tail(300), None, "synthetic prices"

        main.load_data = load_recent_prices
        assert json.loads(M.init())["ok"]
        assert json.loads(M.apply_starter(json.dumps({
            "id": "cash", "amount_inr": 100000, "buy_date": "2024-08-14",
        })))["ok"]
        assert json.loads(M.save_settings(json.dumps({"policy": "static_mix", "execution": "secretary"})))["ok"]
        out = M.full_report(False, True, True)
    """))
    html = Path(result["path"]).read_text()
    data = json.loads(re.search(r'<script id="data" type="application/json">(.*?)</script>', html).group(1))
    assert result["title"] == "Strategy replay" and data["initial_tab"] == "record"
    replay = data["backtest"]
    assert 1 < len(replay["dates"]) < 50
    assert replay["shortened"] is True
    baseline = "Buy & hold (your current portfolio)"
    assert replay["series"][baseline] == [100000] * len(replay["dates"])
    assert all(values[0] == 100000 for values in replay["series"].values())
    assert all(row["ret"] is not None for row in replay["summary"])
    assert all(not entry["executions"] for entry in replay["timelines"][baseline])
    active = replay["active"]
    assert active == "Current strategy and timing"
    timeline = replay["timelines"][active]
    dates = [entry["date"] for entry in timeline]
    assert dates == sorted(set(dates))
    decisions = {entry["date"]: entry["decision"] for entry in timeline if entry["decision"]}
    fills = [event for entry in timeline for event in entry["executions"] if event["type"] == "buy"]
    assert fills
    assert any("observation phase" in note for entry in timeline for note in entry["notes"])
    for fill in fills:
        assert fill["signal_date"] < fill["date"]
        assert any(t["symbol"] == fill["symbol"] and t["side"] == "buy" for t in decisions[fill["signal_date"]]["trades"])
        assert fill["value"] > 0 and fill["cash_change"] == pytest.approx(-fill["value"])
        assert fill["why"]
    summary = next(row for row in replay["summary"] if row["name"] == active)
    assert sum(event.get("fees", 0.0) for entry in timeline for event in entry["executions"]) == pytest.approx(summary["costs"])


def test_risk_parity_replay_shows_a_full_year_of_reviews(home):
    result = ok(call(home, """
        assert json.loads(M.init())["ok"]
        assert json.loads(M.apply_starter(json.dumps({
            "id": "india_mix", "amount_inr": 1000000, "buy_date": "2024-08-14",
        })))["ok"]
        assert json.loads(M.save_settings(json.dumps({"policy": "risk_parity", "execution": "immediate"})))["ok"]
        out = M.full_report(False, True, True, True)
    """))
    html = Path(result["path"]).read_text()
    data = json.loads(re.search(r'<script id="data" type="application/json">(.*?)</script>', html).group(1))
    replay = data["backtest"]
    assert replay["shortened"] is False
    assert (replay["dates"][0], replay["dates"][-1]) == ("2025-10-22", "2026-10-22")
    active = replay["active"]
    assert active == "Risk parity (inverse vol)"
    timeline = replay["timelines"][active]
    assert {date[:7] for date in replay["dates"]} == {entry["date"][:7] for entry in timeline}
    assert any(entry["decision"] for entry in timeline)
    assert any(event["type"] == "buy" for entry in timeline for event in entry["executions"])
    assert replay["series"][active] != replay["series"]["Buy & hold (your current portfolio)"]

    chart = result["chart"]
    assert chart["dates"] == replay["dates"]
    assert chart["series"] == replay["series"]
    assert chart["strategies"] == list(replay["series"])[1:]
    assert chart["baseline"] == next(iter(replay["series"]))
    assert chart["active"] == active and chart["shortened"] is False
    assert chart["events"][active] == {
        entry["date"]: ("execution" if entry["executions"] else "order" if entry["decision"] else "review")
        for entry in timeline
    }


def test_manual_lots_cash_and_fifo_sale(home):
    ok(call(home, "out = M.init()"))
    h = ok(call(home, "out = M.add_lot(json.dumps({'symbol': 'tcs-eq', 'buy_date': '2023-01-10', 'qty': 10, 'price': 3000}))"))
    assert h["lots"][0]["symbol"] == "TCS"
    ok(call(home, "out = M.add_lot(json.dumps({'symbol': 'TCS', 'buy_date': '2025-12-01', 'qty': 5, 'price': 4000}))"))
    h = ok(call(home, "out = M.set_account(json.dumps({'cash_inr': 20000}))"))
    assert h["cash_inr"] == 20000
    bad = call(home, "out = M.add_lot(json.dumps({'symbol': 'TCS', 'buy_date': '2024-01-01', 'qty': -1, 'price': 5}))")
    assert not bad["ok"] and bad["kind"] == "invalid"
    over = call(home, "out = M.apply_trade(json.dumps({'symbol': 'TCS', 'side': 'sell', 'qty': 99, 'price': 4100, 'date': '2026-01-15'}))")
    assert not over["ok"]
    h = ok(call(home, "out = M.apply_trade(json.dumps({'symbol': 'TCS', 'side': 'sell', 'qty': 12, 'price': 4100, 'date': '2026-01-15'}))"))
    # oldest lot (10) goes first as a long-term gain, then 2 of the young lot as short term
    assert [(l["qty"], l["buy_date"]) for l in h["lots"]] == [(3.0, "2025-12-01")]
    assert h["realised_this_fy"]["equity_ltcg"] == 10 * 1100 and h["realised_this_fy"]["equity_stcg"] == 2 * 100
    assert h["cash_inr"] == 20000 + 12 * 4100
    h = ok(call(home, "out = M.delete_lot(0)"))
    assert h["lots"] == []


def test_import_tradebook_snapshot_text_and_yaml(home, tmp_path):
    ok(call(home, "out = M.init()"))
    tb = tmp_path / "trades.csv"
    tb.write_text("symbol,trade_date,trade_type,quantity,price,trade_id\n"
                  "NIFTYBEES,2024-08-14,buy,100,250,1\nNIFTYBEES,2024-09-02,buy,50,260,2\nNIFTYBEES,2025-01-06,sell,120,270,3\n"
                  "TCS-EQ,2024-09-16,buy,4,4000,4\n")
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(tb)!r}, {str(tb)!r}]}}))"))
    assert pv["kind"] == "tradebook" and pv["needs"] == []
    rows = {r["symbol"]: r for r in pv["by_symbol"]}
    assert rows["NIFTYBEES"]["qty"] == 30 and rows["TCS"]["qty"] == 4      # the same file twice does not double count
    st = ok(call(home, "out = M.import_commit()"))
    assert st["lots"] == 2
    # a Groww-style order sheet: title rows above the header, day-first dates, value instead of price
    gw = tmp_path / "orders.csv"
    gw.write_text("Order history,,,,,\n,,,,,\nStock name,Symbol,Type,Quantity,Value,Execution date and time,Order status\n"
                  "Example Co,GOLDBEES,BUY,10,600,25-08-2024 10:15 AM,Executed\nExample Co,GOLDBEES,BUY,10,700,26-08-2024 10:15 AM,Cancelled\n")
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(gw)!r}]}}))"))
    assert pv["kind"] == "tradebook" and pv["by_symbol"][0]["qty"] == 10 and pv["by_symbol"][0]["first"] == "2024-08-25"
    ok(call(home, "out = M.import_commit()"))
    # a holdings list has no dates: the bridge asks for one
    sn = tmp_path / "holdings.csv"
    sn.write_text("Instrument,Qty.,Avg. cost,LTP\nJUNIORBEES,20,700.5,720\nTCS,0,0,4000\n")
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(sn)!r}]}}))"))
    assert pv["kind"] == "snapshot" and pv["needs"] == ["approx_date"]
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(sn)!r}], 'approx_date': '2024-01-05'}}))"))
    assert pv["lots"] == 1 and pv["by_symbol"][0]["cost"] == 20 * 700.5
    st = ok(call(home, "out = M.import_commit()"))
    assert st["symbols"] == ["GOLDBEES", "JUNIORBEES", "NIFTYBEES", "TCS"]
    pv = ok(call(home, "out = M.import_preview(json.dumps({'text': 'BANKBEES 10 @ 500 2024-03-01\\nITBEES 2 lakh 01/04/2024\\n???'}))"))
    assert pv["lots"] == 2 and len(pv["warnings"]) == 1
    st = ok(call(home, "out = M.import_commit()"))
    assert st["lots"] == 6
    d = ok(call(home, "out = M.check(False, True)"))
    assert {r["symbol"] for r in d["execution_blotter"]} >= {"BANKBEES", "ITBEES", "TCS"}
    # backup, wipe, restore
    z = tmp_path / "backup.zip"
    ok(call(home, f"out = M.export_backup({str(z)!r})"))
    assert not ok(call(home, "out = M.clear_holdings()"))["has_holdings"]
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(z)!r}]}}))"))
    assert pv["kind"] == "backup" and "holdings.yaml" in pv["restore_files"]
    assert ok(call(home, "out = M.import_commit()"))["lots"] == 6
    unknown = call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(REPO / 'requirements.txt')!r}]}}))")
    assert not unknown["ok"] and unknown["kind"] == "unknown_file"


def test_profile_other_assets_deposits_settings_and_reports(home):
    ok(call(home, "out = M.init()"))
    p = ok(call(home, "out = M.save_profile(json.dumps({'age': 35, 'risk': 'aggressive', 'monthly_expenses_inr': 50000, 'gross_salary_inr': 3000000}))"))
    assert p["exists"] and p["profile"]["age"] == 35 and abs(p["equity_cap"] - 0.90) < 1e-9 and "30%" in p["tax_note"]
    o = ok(call(home, "out = M.save_other(json.dumps({'kind': 'epf', 'name': 'EPF', 'value_inr': 400000}))"))
    assert o["items"][0]["cls"] == "debt" and len(o["kinds"]) > 5
    assert ok(call(home, "out = M.save_other(json.dumps({'index': 0, 'delete': True}))"))["items"] == []
    f = ok(call(home, "out = M.save_fd(json.dumps({'bank': 'sbi', 'principal': 200000, 'rate': 7.25, 'start': '2025-06-01', 'months': 24}))"))
    assert f["items"][0]["maturity"] == "2027-06-01" and f["items"][0]["after_tax_yield"] < f["items"][0]["effective_yield"]
    assert not call(home, "out = M.save_fd(json.dumps({'bank': 'sbi', 'principal': 1, 'rate': 99, 'months': 12}))")["ok"]
    s = ok(call(home, "out = M.save_settings(json.dumps({'policy': 'buy_hold', 'crash_enabled': True, 'execution': 'immediate'}))"))
    assert (s["policy"], s["crash_enabled"], s["execution"]) == ("buy_hold", True, "immediate")
    ok(call(home, "out = M.apply_starter(json.dumps({'id': 'etf_stock', 'amount_inr': 500000, 'buy_date': '2024-08-14'}))"))
    d = ok(call(home, "out = M.check(False, True)"))
    assert d["policy"] == "buy_hold" and d["fds"] and any(o["kind"] == "fixed_deposit" for o in d["others"])
    r = ok(call(home, "out = M.report('asset_classes')"))
    html = Path(r["path"]).read_text()
    assert "<table>" in html and "<h1>" in html
    r = ok(call(home, "out = M.full_report(False, True)"))
    assert Path(r["path"]).stat().st_size > 50_000


def test_yahoo_chart_parsing_and_transport_hook():
    from pe import yahoo_lite as Y
    payload = {"chart": {"result": [{"meta": {"gmtoffset": 19800}, "timestamp": [1723607100, 1723693500, 1723693500],
                                     "indicators": {"quote": [{"close": [250.0, 251.0, 252.0]}], "adjclose": [{"adjclose": [249.0, None, 251.5]}]}}]}}
    s = Y.parse_chart(payload)
    assert [str(d.date()) for d in s.index] == ["2024-08-14", "2024-08-15"] and list(s) == [249.0, 251.5]
    assert Y.parse_chart({"chart": {"result": None}}).empty
    with pytest.raises(ValueError):
        Y.parse_chart({"chart": {"error": {"description": "No data found"}}})
    Y.set_fetcher(lambda url: json.dumps(payload))
    try:
        df = Y.download(["AAA", "BBB"], "2024-01-01")
        assert list(df.columns) == ["AAA", "BBB"] and len(df) == 2
    finally:
        Y.set_fetcher(None)


def test_markdown_pages_keep_tables_and_escape_html():
    from pe.mobile import md_to_html
    html = md_to_html("# Title\n\n| a | b |\n|---|---|\n| 1 | **x** |\n\n- one\n- two <script>\n")
    assert "<th>a</th>" in html and "<td><b>x</b></td>" in html and "<li>one</li>" in html and "<script>" not in html


def test_password_protected_excel(home, tmp_path):
    """Groww-style protected report: asks for the password, rejects a wrong one, then reads the trades."""
    msoffcrypto = pytest.importorskip("msoffcrypto")
    import io
    import pandas as pd
    ok(call(home, "out = M.init()"))
    plain = io.BytesIO()
    pd.DataFrame({"symbol": ["BANKBEES", "BANKBEES"], "trade_date": ["2024-03-01", "2024-04-01"], "trade_type": ["buy", "buy"],
                  "quantity": [10, 5], "price": [500, 510], "trade_id": [1, 2]}).to_excel(plain, index=False)
    plain.seek(0)
    locked = tmp_path / "orders.xlsx"
    with open(locked, "wb") as f:
        msoffcrypto.OfficeFile(plain).encrypt("ABCDE1234F", f)
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(locked)!r}]}}))"))
    assert pv["needs"] == ["password"]
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(locked)!r}], 'password': 'nope'}}))"))
    assert pv["needs"] == ["password"] and "did not open" in pv["message"]
    pv = ok(call(home, f"out = M.import_preview(json.dumps({{'paths': [{str(locked)!r}], 'password': 'ABCDE1234F'}}))"))
    assert pv["kind"] == "tradebook" and pv["lots"] == 2


def test_partial_backup_preserves_sections_and_cancels_cleanly(home, tmp_path):
    import zipfile

    ok(call(home, "out = M.save_other({'kind':'cash_savings','name':'Test reserve','value_inr':1000})"))
    z = tmp_path / "fictional.zip"
    with zipfile.ZipFile(z, "w") as a:
        a.writestr("config/holdings.yaml", "cash_inr: 17000\nlots: []\n")
        a.writestr("state/app.json", '{"execution":"immediate"}')
    preview = ok(call(home, f"out = M.import_preview({{'paths':[{str(z)!r}]}})"))
    assert set(preview["restore_sections"]) == {"Holdings and cash", "Strategy and timing"}
    assert preview["kept_sections"] == ["Other assets"]
    assert not ok(call(home, "out = M.status()"))["has_holdings"]
    ok(call(home, "out = M.discard_import()"))
    assert not call(home, "out = M.import_commit()")["ok"]
    ok(call(home, f"out = M.import_preview({{'paths':[{str(z)!r}]}})"))
    assert ok(call(home, "out = M.import_commit()"))["settings"]["execution"] == "immediate"
    assert ok(call(home, "out = M.others()"))["items"][0]["value_inr"] == 1000
    assert ok(call(home, "out = M.holdings()"))["cash_inr"] == 17_000
    with zipfile.ZipFile(z, "w") as a:
        a.writestr("config/holdings.yaml", "cash_inr: 1\nlots: []\n")
        a.writestr("state/app.json", "broken")
    assert not call(home, f"out = M.import_preview({{'paths':[{str(z)!r}]}})")["ok"]
    assert not call(home, "out = M.import_commit()")["ok"]
    assert ok(call(home, "out = M.holdings()"))["cash_inr"] == 17_000


def test_edit_preserves_lot_history_and_broker_rules(home):
    h = home / "config" / "holdings.yaml"
    h.write_text("assets: {ORBIT: {currency: USD, sell_only: true, broker: Stock plan}}\n"
                 "lots: [{symbol: ORBIT, qty: 7, price: 2000, buy_date: '2023-01-02', currency: USD, adjusted: [fictional_split]}]")
    ok(call(home, "out = M.update_lot(0, {'symbol':'ORBIT','qty':4,'price':2100,'buy_date':'2023-01-02','currency':'USD'})"))
    import yaml
    saved = yaml.safe_load(h.read_text())
    assert saved["lots"][0]["price"] == 2100 and saved["lots"][0]["adjusted"] == ["fictional_split"]
    assert saved["lots"][0]["currency"] == "USD" and saved["assets"]["ORBIT"]["sell_only"]
    assert saved["assets"]["ORBIT"]["broker"] == "Stock plan"


def test_amount_only_lot_waits_for_a_verified_purchase_price(home):
    ok(call(home, "out = M.add_lot({'symbol':'NIFTYBEES','amount_inr':13000,'buy_date':'2010-01-04'})"))
    res = call(home, "out = M.check(False, True)")
    assert not res["ok"] and res["kind"] == "need_lot_details"
    row = ok(call(home, "out = M.holdings()"))["lots"][0]
    assert row["qty"] is None and row["amount_inr"] == 13_000


def test_record_fill_requires_funding_and_units_on_the_trade_date(home):
    ok(call(home, "out = M.add_lot({'symbol':'EXAMPLE','qty':5,'price':400,'buy_date':'2023-02-10'})"))
    ok(call(home, "out = M.set_account({'cash_inr':500})"))
    before = ok(call(home, "out = M.holdings()"))
    for trade in ({"side": "buy", "qty": 8, "date": "2023-05-01"},
                  {"side": "sell", "qty": 1, "date": "2023-01-01"}):
        res = call(home, f"out = M.apply_trade({dict(trade, symbol='EXAMPLE', price=100)!r})")
        assert res["kind"] == "invalid"
    assert ok(call(home, "out = M.holdings()")) == before
    after = ok(call(home, "out = M.apply_trade({'symbol':'EXAMPLE','side':'buy','qty':5,'price':100,'date':'2023-05-01'})"))
    assert after["cash_inr"] == 0 and len(after["lots"]) == 2


def test_android_startup_needs_no_market_libraries_or_cached_report(home):
    status = ok(call(home, """
        import sys
        from pe import yahoo_lite
        yahoo_lite.set_fetcher(None)
        def unexpected_read():
            raise AssertionError("Cached report read before opening home")
        M._saved_check = unexpected_read
        assert json.loads(M.init(True))["ok"]
        out = M.status(False)
        assert not {"pandas", "numpy", "pe.site", "pe.validate"} & sys.modules.keys()
    """))
    assert not status["has_holdings"] and status["settings"]["policy"]
