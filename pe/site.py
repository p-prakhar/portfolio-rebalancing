"""Build reports/index.html: one self-contained page that answers "is it worth rebalancing, and how?".

Everything (data, styles, scripts) is inlined, so the page works offline and can be opened by double-click.
The only network use is optional: the "live chart" buttons load a TradingView embed when clicked.
"""
from __future__ import annotations

import json
from datetime import date
from pathlib import Path

import numpy as np
import pandas as pd

from .backtest import VARIANTS, Book, compare_variants
from .config import ROOT, Holdings, Settings
from .engine import Plan
from .profile import KINDS, OtherAsset, Profile, guardrails

POLICY_VARIANT = {
    "buy_hold": VARIANTS[1][0], "custom": VARIANTS[2][0], "dual_momentum": VARIANTS[3][0], "xs_momentum": VARIANTS[4][0],
    "trend_vol": VARIANTS[5][0], "risk_parity": VARIANTS[6][0], "daa": VARIANTS[7][0], "core_satellite": VARIANTS[8][0],
    "core_xs": VARIANTS[11][0], "static_mix": VARIANTS[12][0], "rp_blend": VARIANTS[13][0],
    "buy_hold+guard": VARIANTS[14][0], "core_xs+guard": VARIANTS[15][0],
}


def _configured_variant(settings: Settings) -> tuple:
    policy = settings.strategy["policy"]
    if (settings.strategy.get("crash") or {}).get("enabled") and not policy.endswith("+guard"):
        policy += "+guard"
    execution = settings.timing["execution"]
    return next((v for v in VARIANTS if v[1:] == (policy, execution, True)),
                ("Current strategy and timing", policy, execution, True))


def replay_lookback(settings: Settings) -> int:
    strategy = settings.strategy
    xs = strategy["xs"]
    return max(252, strategy["dual_momentum"]["lookback"], max(xs["lookbacks"]) + xs["skip_recent"])


def replay_portfolio(h: Holdings, px, vix, settings: Settings, start, fx) -> tuple | None:
    """Reserve the early closes for signals before comparing strategies."""
    eligible = px.index[replay_lookback(settings):]
    days = eligible[eligible >= start]
    if len(days) < 2:
        return None
    active = _configured_variant(settings)
    variants = VARIANTS if active in VARIANTS else [*VARIANTS, active]
    curves, table, books = compare_variants(h.lots, px, vix, settings, days[0], fx, variants,
                                            initial_cash=h.cash_inr, capture_steps=True)
    return curves, table, books, start


def _tv_symbol(settings: Settings, sym: str) -> str | None:
    a = settings.assets.get(sym)
    if sym == "CASH" or a is None:
        return None
    if a.currency == "USD":
        return {"SPY": "AMEX:SPY", "QQQ": "NASDAQ:QQQ", "EFA": "AMEX:EFA", "EEM": "AMEX:EEM", "GLD": "AMEX:GLD", "TLT": "NASDAQ:TLT"}.get(sym, sym)
    return f"NSE:{sym}"


def _timeline(book: Book, settings: Settings) -> list[dict]:
    days = {}

    def entry(day: str) -> dict:
        return days.setdefault(day, {"date": day, "decision": None, "executions": [], "notes": []})

    for decision in book.journal:
        entry(decision["date"])["decision"] = decision
    for event in book.executions:
        entry(event["date"])["executions"].append({**event, "tv": _tv_symbol(settings, event["symbol"]) if "symbol" in event else None})
    for day, kind, message in book.log:
        if kind in ("WAIT", "HOLD"):
            entry(str(day))["notes"].append(message)
    for day, message in book.replay_steps:
        entry(day)["notes"].append(message)
    return [days[day] for day in sorted(days)]


def _verdict(plan: Plan, settings: Settings, bt_table: pd.DataFrame | None, validation: dict | None,
             price_issue: str = "", *, replay_variant: str | None = None) -> dict:
    pol = settings.strategy["policy"]
    if settings.strategy.get("crash", {}).get("enabled") and "+" not in pol and pol + "+guard" in POLICY_VARIANT:
        pol += "+guard"
    actionable = [t for t in plan.trades if not t.kind.startswith("harvest")]
    # Optional harvesting follows the rotation in the planner and has its own costs
    # and tax effects. Skipping it must leave the allocation decision unchanged.
    cost = sum(t.cost for t in actionable)
    tax = max(0.0, sum(t.tax_now for t in actionable))
    friction = (cost + tax) / plan.nav if plan.nav else 0
    variant = POLICY_VARIANT.get(pol)
    ev_lines, delta = [], None
    replay_variant = replay_variant or variant
    if bt_table is not None and replay_variant in bt_table.index:
        bh = bt_table.iloc[0]
        me = bt_table.loc[replay_variant]
        delta = me["after_tax_return_liquidated"] - bh["after_tax_return_liquidated"]
        ev_lines.append(f"In the replay, this strategy returned {me['after_tax_return_liquidated']:+.1%} after tax vs {bh['after_tax_return_liquidated']:+.1%} for doing nothing "
                        f"({delta * 100:+.1f} points).")
    label = None
    if validation and variant in validation.get("windows", {}):
        from .validate import verdicts
        label = verdicts(validation, VARIANTS[0][0]).get(variant, "baseline")
        w = validation["windows"][variant]
        if w.get("win_rate") is not None and variant != VARIANTS[0][0]:
            ev_lines.append(f"Over {validation['years']:.0f} years in {w['windows']} rolling {validation['window_years']}-year windows it beat buy & hold in {w['win_rate']:.0%} of them "
                            f"(median {w['median_excess'] * 100:+.1f} points a year, worst {w['worst_excess'] * 100:+.1f}). Verdict: {label}.")
    risk_exit = [t for t in actionable if t.kind == "risk_exit"]
    harvests = sum(t.side == "sell" and t.kind.startswith("harvest") for t in plan.trades)
    sells = [t for t in actionable if t.side == "sell"]
    buys = [t for t in actionable if t.side == "buy" and t.symbol != "CASH"]
    call = "HOLD"
    if price_issue:
        basis, head, why = "prices", "Check prices before making a move.", [price_issue]
    elif not (sells or buys):
        if plan.deferred or plan.blocked:
            basis, head = "deferred", "Give these holdings more time."
            why = [(plan.deferred + plan.blocked)[0]]
        elif harvests:
            basis, head = "harvest", "Keep your mix. There is a tax opportunity to review."
            why = ["The proposed sale and repurchase would reset the cost of a holding for tax purposes."]
        else:
            basis, head = "hold", "You can leave your mix as it is."
            why = ["Your chosen strategy has no allocation changes for this check."]
    elif risk_exit:
        if friction <= 0.03:
            call, basis, head = "REBALANCE", "risk", "Review a move to reduce risk."
            why = [f"The risk signal is active ({plan.target.risk_reason or 'market below trend'}). "
                   f"Estimated fees and additional tax come to {friction:.2%} of the portfolio."]
        else:
            basis, head = "friction", "The defensive move is expensive."
            why = [f"Estimated fees and additional tax are {friction:.2%} of the portfolio, above the model's 3% limit for a defensive move."]
    elif not sells:
        call, basis, head = "REBALANCE", "cash", "Your available cash can fill gaps in your mix."
        why = [f"The model can allocate Rs {sum(t.value for t in buys):,.0f} toward underweight holdings using cash already available."]
    elif label == "no reliable edge":
        basis, head = "evidence", "Keep your mix for now."
        why = ["The longer rolling-window comparison found no dependable advantage for this rotation after tax."]
    else:
        call, basis, head = "REBALANCE", "rotation", "There is a rebalance worth reviewing."
        why = ["The estimated benefit of each proposed rotation cleared the planner's fee and tax hurdle. "
               "Open a sale to see its estimate, costs and lots."]
    return {"call": call, "basis": basis, "headline": head, "reasons": why + ev_lines, "cost": cost, "tax": tax, "friction_pct": friction,
            "n_harvest": harvests,
            "delta": delta, "policy": pol, "label": label, "n_trades": len(actionable)}


def _blotter(plan: Plan, settings: Settings, px: pd.DataFrame) -> list[dict]:
    """One row per asset held or targeted: exact shares, weights, drift, cost model and tax estimate (the UI applies the theta rule)."""
    from .costs import leg_cost
    from .tax import effective_rate
    pos = plan.positions
    cur_val = pos.groupby("symbol").value.sum().to_dict() if not pos.empty else {}
    cur_qty = pos.groupby("symbol").qty.sum().to_dict() if not pos.empty else {}
    nav = plan.nav
    cash_now = nav - sum(cur_val.values())
    tw = plan.target.weights
    tgt_val = dict(cur_val) if tw is None else {k: v * nav for k, v in tw.items()}
    if cash_now > 1:
        cur_val["CASH"] = cur_val.get("CASH", 0) + cash_now
        if tw is None:
            tgt_val["CASH"] = cur_val["CASH"]
    # Same-index twins (e.g. SETFNIF50 for NIFTYBEES) share one target weight; split it across the twins you hold, pro rata to value.
    groups: dict[str, list[str]] = {}
    for sym in set(cur_val) | set(tgt_val):
        if sym in settings.assets:
            groups.setdefault(settings.assets[sym].equivalent_of or sym, []).append(sym)
    for prim, members in groups.items():
        if len(members) < 2:
            continue
        total = sum(tgt_val.get(m, 0.0) for m in members)
        held = [m for m in members if cur_val.get(m, 0) > 0] or [prim]
        base = sum(cur_val.get(m, 0.0) for m in held) or 1.0
        for m in members:
            tgt_val[m] = total * cur_val.get(m, 0.0) / base if m in held and base else 0.0
        if held == [prim] and not any(cur_val.get(m, 0) > 0 for m in held):
            tgt_val[prim] = total
    engine = {}
    for t in plan.trades:
        if not t.kind.startswith("harvest"):
            engine[t.symbol] = t.side.upper()
    rows = []
    for sym in sorted(set(cur_val) | set(tgt_val), key=lambda k: -(max(cur_val.get(k, 0), tgt_val.get(k, 0)))):
        if sym not in px or sym not in settings.assets or px[sym].dropna().empty:
            continue
        a = settings.assets[sym]
        price = float(px[sym].dropna().iloc[-1])
        v0 = max(nav * 0.01, 10_000)
        try:
            c1 = leg_cost(settings, a, "buy", v0, price, plan.usd_inr)
            c2 = leg_cost(settings, a, "buy", 2 * v0, price, plan.usd_inr)
        except Exception:
            c1 = c2 = 0.0
        pct = max(0.0, (c2 - c1) / v0)
        fixed = max(0.0, c1 - pct * v0)
        taxr = 0.0
        if not pos.empty and sym in set(pos.symbol):
            sub = pos[pos.symbol == sym]
            gains = sum(max(float(r.gain), 0.0) * effective_rate(r.bucket, settings) for _, r in sub.iterrows())
            taxr = gains / max(float(sub.value.sum()), 1.0)
        rows.append({"symbol": sym, "name": a.name, "price": round(price, 4), "cur_value": round(cur_val.get(sym, 0.0)), "tgt_value": round(tgt_val.get(sym, 0.0)),
                     "cur_shares": round(cur_qty.get(sym, 0.0), 4) if sym != "CASH" else round(cur_val.get(sym, 0.0) / price, 4),
                     "cost_fixed": round(fixed, 2), "cost_pct": round(pct, 6), "tax_rate_on_sale": round(taxr, 5), "engine": engine.get(sym, ""),
                     "lt_note": "" if pos.empty or sym not in set(pos.symbol) else ("all long term" if bool(pos[pos.symbol == sym].long_term.all()) else "has short-term lots")})
    return rows


def _momentum_matrix(plan: Plan, settings: Settings, px: pd.DataFrame) -> list[dict]:
    """12-1 month return R, annualised volatility over the same window, M = R / vol and its cross-sectional z-score."""
    lb = max(settings.strategy["xs"]["lookbacks"])
    skip = settings.strategy["xs"]["skip_recent"]
    tiers = {"NIFTYBEES": "Large cap", "SETFNIF50": "Large cap", "JUNIORBEES": "Next 50", "MID150BEES": "Mid cap", "LOWVOLIETF": "Factor", "MOM30IETF": "Factor"}
    syms = [s for s in settings.rotatable() if s in px] + [s for s in plan.positions.symbol.unique() if s in px and s not in settings.rotatable()] if not plan.positions.empty else settings.rotatable()
    rows = []
    for sym in dict.fromkeys(syms):
        s = px[sym].dropna()
        if sym == "CASH" or len(s) < lb + skip + 5:
            continue
        win = s.iloc[-(lb + 1):-skip]
        r = float(win.iloc[-1] / win.iloc[0] - 1)
        rets = win.pct_change().dropna()
        sig = float(np.sqrt(252 / (len(rets) - 1) * ((rets - rets.mean()) ** 2).sum()))
        a = settings.assets[sym]
        rows.append({"symbol": sym, "name": a.name, "region": "US" if a.currency == "USD" else "India", "sleeve": a.sleeve, "tier": tiers.get(sym, ""),
                     "R": r, "sigma": sig, "M": r / sig if sig > 0 else None, "held": sym in set(plan.positions.symbol) if not plan.positions.empty else False,
                     "in_target": bool(plan.target.weights and plan.target.weights.get(sym, 0) > 0.005)})
    ms = np.array([x["M"] for x in rows if x["M"] is not None])
    mu, sd = (ms.mean(), ms.std(ddof=0)) if len(ms) else (0, 1)
    for x in rows:
        x["z"] = None if x["M"] is None or sd == 0 else float((x["M"] - mu) / sd)
    rows.sort(key=lambda x: -(x["M"] if x["M"] is not None else -9))
    for i, x in enumerate(rows, 1):
        x["rank"] = i
    return rows


def _regime_filter(plan: Plan, settings: Settings, px: pd.DataFrame) -> dict:
    sym = settings.strategy["dual_momentum"]["equity"]
    s = px[sym].dropna()
    sma = float(s.iloc[-200:].mean())
    p = float(s.iloc[-1])
    eng = plan.target.regime or {}
    cash_w = None if plan.target.weights is None else float(plan.target.weights.get("CASH", 0.0))
    tail = s.iloc[-260:]
    sma_s = s.rolling(200).mean().iloc[-260:]
    series = {"dates": [str(d.date()) for d in tail.index], "price": [round(float(v), 2) for v in tail],
              "sma": [None if pd.isna(v) else round(float(v), 2) for v in sma_s]}
    return {"benchmark": sym, "series": series, "price": round(p, 2), "sma200": round(sma, 2), "gap": p / sma - 1, "state": "RISK_ON" if p > sma else "CASH_PRESERVATION",
            "engine_label": (eng.get("label") or "").replace("_", "-"), "vix": eng.get("vix"), "target_cash_weight": cash_w}


def _platform(settings: Settings, sym: str, side: str = "sell") -> str:
    a = settings.assets.get(sym)
    if a and a.broker:
        return a.broker
    if a and a.currency == "USD":
        return "your LRS broker account (IBKR, INDmoney or Vested)" if side == "buy" else "the US broker that holds it"
    if a and a.venue == "mutual_fund":
        return "the fund house website, MF Central or the platform you bought it on"
    return "Kite (or your Indian broker)"


def _steps(plan: Plan, settings: Settings, timing: list[str]) -> list[dict]:
    steps = [{"title": "Check your lots are current", "detail": "Open the shell (`python main.py shell`) and re-import your latest Kite tradebook / E*TRADE file if you traded since the last import. Stale lots give wrong tax numbers.", "cmd": "python main.py shell"}]
    acts = [t for t in plan.trades if not t.kind.startswith("harvest")]
    sells = [t for t in acts if t.side == "sell"]
    buys = [t for t in acts if t.side == "buy"]
    if timing:
        steps.append({"title": "Check the timing rule", "detail": "\n".join(timing).replace("**", "")})
    for t in sells:
        lots = "; ".join(f"{q:,.2f} units of the {l.buy_date} lot" for l, q in t.lots) or "see report"
        tax = f" Estimated change in tax this year: Rs {t.tax_now:+,.0f}."
        asset = settings.assets[t.symbol]
        action = "Review a permitted sale of" if asset.stock_plan else "Sell"
        steps.append({"title": f"{action} {t.qty:,.2f} {t.symbol} (about Rs {t.value:,.0f})",
                      "detail": f"Review the sale in {_platform(settings, t.symbol)}. {_order_units(asset)} "
                                f"Lots used: {lots}.{tax} Estimated fees Rs {t.cost:,.0f}.",
                      "symbol": t.symbol, "why": t.why[:3]})
        if asset.sell_only and asset.currency == "USD":
            steps.append({"title": "Check where the sale proceeds will settle", "detail":
                          "This stock-plan account only permits sales. If you use the proceeds elsewhere, "
                          "check the transfer time, currency conversion and fees with your broker first."})
    if sells and buys:
        steps.append({"title": "Wait for the sale to settle", "detail": "NSE sales settle the next trading day (T+1); US sales settle T+1 as well. Proceeds show as cash in the broker app."})
    for t in buys:
        if t.symbol == "CASH":
            steps.append({"title": f"Park about Rs {t.value:,.0f} in the cash sleeve", "detail": "Use a liquid or arbitrage fund (Coin > Mutual funds), or leave it in your bank sweep. The model uses an arbitrage fund as proxy.", "symbol": "CASH"})
            continue
        steps.append({"title": f"Buy about Rs {t.value:,.0f} of {t.symbol}",
                      "detail": f"Review the purchase in {_platform(settings, t.symbol, 'buy')}. {_order_units(settings.assets[t.symbol])} "
                                f"Estimated fees Rs {t.cost:,.0f}.",
                      "symbol": t.symbol, "why": t.why[:3]})
    steps.append({"title": "Record what you actually did", "detail": "Re-import your tradebook in the shell (or edit config/holdings.yaml with your real fills), then run `python main.py reset-window` to close the execution window.", "cmd": "python main.py reset-window"})
    return steps


def _order_units(asset) -> str:
    if asset.venue == "mutual_fund":
        return "Use the fund's purchase or redemption form. Record the allotted units and NAV from the confirmation."
    if asset.currency == "USD":
        return "Check the broker's live USD quote. The plan values the position in INR. Confirm the quantity your account accepts."
    return "Check the current INR quote and the whole units your broker accepts before placing a delivery order."


def _factors(plan: Plan, settings: Settings, profile: Profile | None, validation: dict | None, verdict: dict) -> list[dict]:
    pos = plan.positions
    f = []
    if not pos.empty:
        lt = pos[pos.long_term].value.sum()
        st = pos[~pos.long_term].value.sum()
        soon = pos[(~pos.long_term) & (pos.days_to_lt > 0) & (pos.days_to_lt <= 90)]
        f.append({"name": "Tax", "status": "warn" if verdict["tax"] > 0 else "ok",
                  "line": f"Estimated additional tax on allocation changes is Rs {verdict['tax']:,.0f}",
                  "detail": f"Long term holdings Rs {lt:,.0f}, short term Rs {st:,.0f}. Equity LTCG {settings.tax['equity_ltcg_rate']:.1%} above Rs {settings.tax['ltcg_exemption']:,.0f}/yr, STCG {settings.tax['equity_stcg_rate']:.0%}. "
                            + (f"{len(soon)} lot(s) turn long term within 90 days, so waiting can save tax." if len(soon) else "")})
    f.append({"name": "Costs", "status": "ok" if verdict["friction_pct"] < 0.01 else "warn", "line": f"Rs {verdict['cost']:,.0f} in fees ({verdict['cost'] / max(plan.nav, 1):.2%})",
              "detail": "Brokerage, STT, exchange and SEBI fees, GST, stamp duty, DP charge and bid-ask spread; IBKR commission and currency conversion for US assets."})
    reg = plan.target.regime or {}
    if reg:
        f.append({"name": "Market regime", "status": {"calm": "ok", "caution": "warn", "risk_off": "bad"}.get(reg["label"], "info"),
                  "line": reg["label"].replace("_", "-"), "detail": " ".join(reg["why"])})
    dm = plan.target.dual
    if dm:
        f.append({"name": "Dual momentum", "status": "ok" if dm["choice"] in (None, settings.strategy["dual_momentum"]["equity"]) else "bad",
                  "line": f"prefers {dm['choice']}", "detail": " ".join(dm["why"])})
    if plan.target.scores is not None and len(plan.target.scores):
        top = plan.target.scores.head(3)
        f.append({"name": "Cross-sectional momentum", "status": "info", "line": "top: " + ", ".join(top.index),
                  "detail": "Ranks the India, US and gold universe by 6- and 12-month return per unit of volatility (skipping the last month), and only holds assets that also beat cash."})
    if plan.ta:
        down = [s for s, r in plan.ta.items() if r.score < -1]
        f.append({"name": "Trend of what you hold", "status": "bad" if down else "ok", "line": f"{len(down)} of {len(plan.ta)} in downtrend",
                  "detail": "; ".join(f"{s}: {r.verdict or ('score %+.1f' % r.score)}" for s, r in plan.ta.items())})
    f.append({"name": "Timing", "status": "info", "line": f"{settings.timing['window_days']}-day window",
              "detail": "Secretary rule: watch the first ~37% of the window without acting, then take the first price better than all you saw. Exits that cut risk skip it."})
    if validation:
        f.append({"name": "10-year evidence", "status": "ok" if verdict.get("label") in ("robust edge", "promising, not proven") else "warn",
                  "line": verdict.get("label") or "n/a", "detail": f"Rolling-window test over {validation['years']:.0f} years against doing nothing; see the table below."})
    if profile:
        f.append({"name": "You", "status": "info", "line": f"age {profile.age}, {profile.risk}",
                  "detail": f"Equity guide {profile.equity_cap():.0%} of everything you own. Horizon {profile.horizon_years} years."})
    return f


def build(plan: Plan, settings: Settings, timing: list[str], px: pd.DataFrame, bt: tuple | None, profile: Profile | None,
          others: list[OtherAsset], validation: dict | None, data_note: str, usd_inr: float | None,
          universe: list[dict] | None = None, price_issue: str = "") -> dict:
    sleeve = lambda s: settings.assets[s].sleeve if s in settings.assets else "other"
    pos = plan.positions
    cur = pos.groupby("symbol").value.sum().to_dict() if not pos.empty else {}
    tw = plan.target.weights
    nav = plan.nav
    if tw is None:
        tgt = dict(cur)
    else:
        tgt = {k: v * nav for k, v in tw.items()}
    cash_now = nav - sum(cur.values())
    if cash_now > 1:
        cur["CASH"] = cur.get("CASH", 0) + cash_now
    nodes = lambda d: [{"symbol": k, "name": settings.assets[k].name if k in settings.assets else k, "value": round(v), "sleeve": sleeve(k)}
                       for k, v in sorted(d.items(), key=lambda kv: -kv[1]) if v > 1]
    bt_table = bt[1] if bt else None
    if not pos.empty:
        missing = sorted(set(pos.loc[~pos.quoted, "symbol"]))
        if missing:
            missing_note = f"{', '.join(missing)} valued at purchase cost because a current price is missing."
            price_issue = (price_issue + " " + missing_note).strip()
    replay_variant = _configured_variant(settings)[0] if bt is not None else None
    verdict = _verdict(plan, settings, bt_table, validation, price_issue, replay_variant=replay_variant)
    if verdict["call"] != "REBALANCE":
        timing = []
    waits = [l for l in timing if "**wait**" in l]
    if verdict["call"] == "REBALANCE" and waits:
        verdict["reasons"].append(f"Timing: don't place the orders on day one. {len(waits)} leg(s) are in the observation phase of the {settings.timing['window_days']}-day window, "
                                  "and the checklist below says which day to act. Moves that cut risk are exempt.")
    equity_now = sum(v for k, v in cur.items() if sleeve(k) in ("india_equity", "global_equity"))
    equity_after = None
    if verdict["call"] == "REBALANCE":
        moves = [t for t in plan.trades if not t.kind.startswith("harvest")]
        equity_change = sum((t.value if t.side == "buy" else -t.value) for t in moves
                            if sleeve(t.symbol) in ("india_equity", "global_equity"))
        total_after_fees = nav + sum(o.value_inr for o in others) - sum(t.cost for t in moves)
        if total_after_fees > 0:
            equity_after = (equity_now + equity_change + sum(o.value_inr for o in others if o.asset_class == "equity")) / total_after_fees
    emp = profile.employer_ticker.upper() if profile and profile.employer_ticker else ""
    guards = guardrails(profile, others, equity_now, nav, cur.get(emp, 0.0), equity_after)
    trades = []
    for t in plan.trades:
        trades.append({"symbol": t.symbol, "side": t.side, "value": round(t.value), "qty": round(t.qty, 4), "price": round(t.price, 2), "kind": t.kind,
                       "cost": round(t.cost), "tax_now": round(t.tax_now), "why": t.why, "tv": _tv_symbol(settings, t.symbol),
                       "currency": settings.assets[t.symbol].currency, "venue": settings.assets[t.symbol].venue,
                       "platform": _platform(settings, t.symbol, t.side), "order_units": _order_units(settings.assets[t.symbol]),
                       "lots": [{"buy_date": str(l.buy_date), "qty": round(q, 4)} for l, q in t.lots]})
    holdings = []
    for _, r in pos.iterrows():
        holdings.append({"symbol": r.symbol, "buy_date": str(r.buy_date), "qty": round(r.qty, 3), "cost": round(r.cost), "value": round(r.value), "gain": round(r.gain),
                         "term": "long term" if r.long_term else f"short term ({r.days_to_lt} days to long)"})
    data = {"asof": str(plan.as_of), "nav": round(nav), "data_note": data_note, "usd_inr": usd_inr, "verdict": verdict, "guardrails": guards,
            "current": nodes(cur), "target": nodes(tgt), "trades": trades, "holdings": holdings, "factors": _factors(plan, settings, profile, validation, verdict),
            "steps": _steps(plan, settings, timing) if verdict["call"] == "REBALANCE" else [
                {"title": "Review this check", "detail": verdict["reasons"][0]}],
            "timing": timing, "notes": plan.notes[:6], "policy_why": plan.target.why,
            "others": [{"kind": o.kind, "name": o.name, "value": round(o.value_inr), "cls": o.asset_class} for o in others],
            "universe": universe, "profile": profile.__dict__ if profile else None, "policy": settings.strategy["policy"], "validation": None, "backtest": None}
    from .concentration import review, trading_review
    data["concentration"] = review(plan, settings, px, profile, others, price_issue)
    data["stock_window"] = trading_review(plan.trades, settings)
    if data["stock_window"]:
        for factor in data["factors"]:
            if factor["name"] == "Timing":
                factor.update(line="Check employer restrictions", detail=data["stock_window"])
    if data["concentration"] and verdict["call"] == "HOLD" and not price_issue:
        risk = data["concentration"]
        if any(r.get("case", {}).get("breach") for r in risk["rows"]) or risk.get("joint", {}).get("breach"):
            verdict["headline"] = "Your strategy holds. Review concentrated stock risk separately."
    data["regime_filter"] = _regime_filter(plan, settings, px)
    xs = settings.strategy["xs"]
    data["rebalance_parameters"] = {"lookback": max(xs["lookbacks"]), "skip": xs["skip_recent"], "top_k": xs["top_k"], "theta_default": 0.015, "theta_min": 0.005, "theta_max": 0.05,
                                    "sma": settings.strategy["dual_momentum"]["sma"], "core_weight": settings.strategy.get("core_weight"), "check_frequency": settings.timing["check_frequency"],
                                    "ltcg_exemption": settings.tax["ltcg_exemption"]}
    data["execution_blotter"] = _blotter(plan, settings, px)
    # the flow diagram uses the same twin-aware targets as the blotter, so both views agree
    data["target"] = nodes({r["symbol"]: r["tgt_value"] for r in data["execution_blotter"] if r["tgt_value"] > 1})
    data["cross_sectional_universe"] = _momentum_matrix(plan, settings, px)
    if validation:
        from .validate import verdicts
        v = verdicts(validation, VARIANTS[0][0])
        data["validation"] = {"start": validation["start"], "end": validation["end"], "years": validation["years"], "window_years": validation["window_years"],
                              "rows": [{"name": n, **validation["full"][n], **validation["windows"][n], "verdict": v.get(n, "baseline")} for n in validation["full"]],
                              "curves": validation.get("curves")}
    if bt:
        curves, table, books, requested_start = bt
        timelines = {name: _timeline(book, settings) for name, book in books.items()}
        used = sorted({e["symbol"] for book in books.values() for e in book.executions if "symbol" in e and e["symbol"] in px and e["symbol"] != "CASH"})
        win = px.loc[curves.index[0] - pd.Timedelta(days=100):curves.index[-1], used].ffill()
        dates = [str(d.date()) for d in win.index]
        pxn = {s: [None if pd.isna(v) else round(float(v), 2) for v in win[s]] for s in used}
        data["backtest"] = {"dates": [str(d.date()) for d in curves.index],
                            "series": {c: curves[c].astype(float).tolist() for c in curves.columns},
                            "summary": [{"name": n, "ret": r["return"], "after_tax": r["after_tax_return_liquidated"], "mdd": r["max_drawdown"], "taxes": r["taxes_paid"], "costs": r["costs"],
                                         "turnover": r["turnover_x"]} for n, r in table.iterrows()],
                            "timelines": timelines, "px_dates": dates, "px": pxn, "active": replay_variant,
                            "shortened": px.index.searchsorted(requested_start) < replay_lookback(settings)}
    return data


def crash_block(plan: Plan, settings: Settings, h, px: pd.DataFrame, vix, usd_inr: float | None, fy_realised: dict) -> dict | None:
    """Crash guard status, the exit drills for the elevated and crisis levels, and the last `crash-test` if one was run."""
    from . import crash
    if not settings.strategy.get("crash"):
        return None
    a = plan.target.guard or crash.assess(px, vix, settings)
    drills = {str(lv): crash.drill(h.lots, h.cash_inr, px, vix, settings, fy_realised, usd_inr, lv) for lv in (2, 3)}
    tpath = ROOT / "reports" / "crash_test.json"
    return {"assess": a, "drills": drills, "enabled": bool(settings.strategy["crash"]["enabled"]),
            "test": json.loads(tpath.read_text()) if tpath.exists() else None, "plan_cuts": a["level"] >= 2}


def _clean(o):
    """NaN/inf are not valid JSON; make them null."""
    if isinstance(o, float):
        return o if np.isfinite(o) else None
    if isinstance(o, dict):
        return {k: _clean(v) for k, v in o.items()}
    if isinstance(o, (list, tuple)):
        return [_clean(v) for v in o]
    if isinstance(o, (np.bool_, np.floating, np.integer)):
        return _clean(o.item())
    return o


def render(data: dict, out: Path) -> Path:
    from .reader import theme
    tpl = (Path(__file__).parent / "site_template.html").read_text().replace("__THEME__", theme())
    blob = json.dumps(_clean(data), default=str).replace("</", "<\\/")
    out.parent.mkdir(exist_ok=True)
    out.write_text(tpl.replace("__DATA__", blob))
    return out
