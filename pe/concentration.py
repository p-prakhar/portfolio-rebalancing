"""Read-only issuer review. All marks and cost bases are already in rupees."""
from __future__ import annotations

from math import floor, isfinite, sqrt

import numpy as np
import pandas as pd

from .tax import bucket_for, marginal_tax


WINDOW_NOTE = ("Check the company trading window, any required pre-clearance and broker restrictions first. "
               "Do not trade while aware of material nonpublic information. "
               "Wait for settlement before using any proceeds.")


def trading_review(trades, settings):
    names = sorted({t.symbol for t in trades if settings.assets[t.symbol].stock_plan})
    if names:
        dates = [settings.assets[s].blackout_until for s in names if settings.assets[s].blackout_until]
        note = f"Recorded restriction through {max(dates)}. " if dates else ""
        return f"Employer shares ({', '.join(names)}) need a separate review. {note}{WINDOW_NOTE}"


def _bounded(value, low, high):
    x = float(value)
    if not isfinite(x) or not low <= x <= high:
        raise ValueError(f"Expected a value from {low:g} to {high:g}.")
    return x


def scenario(nav, positions, *, budget=.05, decline=.50, move=-.30, second=-.30, fx=0, vest=0):
    """One shared loss budget, allocated pro rata to current exposure when both fall.

    The comparison treats the excess as diversified into assets flat in INR. Currency
    shocks compound with each USD return. The loss budget uses a separate INR stress.
    """
    nav = _bounded(nav, .01, 1e18)
    budget, decline = _bounded(budget, .001, .5), _bounded(decline, .01, 1)
    move, second = _bounded(move, -1, 2), _bounded(second, -1, 2)
    fx, vest = _bounded(fx, -.5, .5), _bounded(vest, 0, 1e8)
    if not 1 <= len(positions) <= 2:
        raise ValueError("Select one or two companies.")
    if vest and not positions[0]["employer"]:
        raise ValueError("Select the employer first to model a vest.")
    amounts, stress, moves = [], [], []
    for p, shock in zip(positions, (move, second)):
        price = _bounded(p["price"], 1e-10, 1e12)
        qty = _bounded(p["qty"], 0, 1e16)
        amounts.append(price * qty)
        stress.append(max(decline, _bounded(p.get("drawdown") or 0, 0, 1)))
        moves.append((1 + shock) * (1 + fx if p["usd"] else 1) - 1)
    extra = vest * float(positions[0]["price"])
    amounts[0] += extra
    total = nav + extra
    risk = sum(a * s for a, s in zip(amounts, stress))
    scale = min(1., budget * total / risk) if risk else 1.
    cap = min(1., budget * sum(amounts) / risk) if risk else min(1., budget / decline)
    parts = []
    staged_risk = 0.
    for p, a, change, shock in zip(positions, amounts, moves, stress):
        # Round retained shares down. A fractional sale is illustrative for fractional holdings.
        price = float(p["price"])
        qty = a / price
        keep = min(qty, floor(qty * scale + 1e-9)) if scale < 1 else qty
        staged_risk += (qty - (qty - keep) / 4) * price * shock
        parts.append(dict(symbol=p["symbol"], weight=a / total, keep=keep, excess=qty-keep,
                          change=a * change, after=keep * price * change, stress=shock))
    return dict(total=total, parts=parts, weight=sum(amounts)/total, cap=cap, extra=extra,
                risk=risk, staged_risk=staged_risk, budget=budget * total, breach=scale < 1,
                change=sum(p["change"] for p in parts), after=sum(p["after"] for p in parts),
                dilute=max(0., risk / budget - total))


def _metrics(px, symbol, benchmark):
    prices = px[symbol].tail(1261)
    prices = prices.where(np.isfinite(prices) & (prices > 0))
    # Never bridge missing observations or report a partial window as a full one.
    if prices.isna().any():
        prices = prices.iloc[np.flatnonzero(prices.isna())[-1] + 1:]
    returns = prices.pct_change(fill_method=None).dropna()
    metrics = {"sessions": len(returns)}
    for n in (20, 60, 252):
        metrics[f"vol{n}"] = float(returns.tail(n).std() * sqrt(252)) if len(returns) >= n else None
    if len(returns) >= 20:
        low = (prices / prices.cummax() - 1).idxmin()
        high = prices.loc[:low].idxmax()
        worst = returns.tail(252).idxmin()
        metrics.update(drawdown=float(1 - prices[low] / prices[high]), peak=str(high.date()),
                       trough=str(low.date()), worst=float(returns[worst]), worst_day=str(worst.date()),
                       from_high=float(prices.iloc[-1] / prices.tail(253).max() - 1))
    if benchmark in px:
        ref = px[benchmark].where(px[benchmark] > 0).pct_change(fill_method=None)
        both = pd.concat([returns, ref], axis=1).tail(252).dropna()
        if len(both) >= 60 and both.iloc[:, 1].var() > 1e-14 and both.iloc[:, 0].var() > 1e-14:
            a, b = both.iloc[:, 0], both.iloc[:, 1]
            metrics.update(beta=float(a.cov(b) / b.var()), correlation=float(a.corr(b)), matched=len(both))
    return metrics


def _replay(px, rows):
    """Last year, current starting weights, other holdings flat, no costs, taxes or vests.

    Use a fixed 10% comparison so future drawdown data cannot influence a past trim.
    Month-end signals act on the following session. All paths self-finance.
    """
    cols = list(dict.fromkeys(k for r in rows for k in (r["symbol"], r["benchmark"])))
    if not all(k in px for k in cols):
        return None
    dates = px.index
    start = dates.searchsorted(dates[-1] - pd.DateOffset(years=1), side="right") - 1
    if start < 0:
        return None
    hist = px[cols].iloc[start:]
    if len(hist) < 220 or not (np.isfinite(hist) & (hist > 0)).all().all():
        return None
    rel = hist / hist.iloc[0]
    weights = np.array([r["weight"] for r in rows])
    weight = float(weights.sum())
    stocks = rel[[r["symbol"] for r in rows]].to_numpy() @ weights
    funds = rel[[r["benchmark"] for r in rows]].to_numpy() @ (weights / weight)
    goal = min(1., .1 / weight)
    days = hist.index
    quarters = [days.searchsorted(days[0] + pd.DateOffset(months=m)) for m in (0, 3, 6, 9)]
    months = days.to_period("M")
    checks = np.flatnonzero(months[1:] != months[:-1]) + 1
    recovery = next((i for i in checks if stocks[i-1] >= 1.10 * weight), None)
    paths = []
    for key, name in (("hold", "Keep shares"), ("start", "Trim at start"), ("stage", "Four tranches"),
                      ("rally", "Wait for +10%"), ("band", "10–15% band"), ("exit", "Diversify all")):
        left, units, events = 1., 0., []
        values = 1 - weight + stocks
        if key == "band":
            decisions = [0, *checks]
        elif key == "rally":
            decisions = [recovery] if recovery is not None else []
        elif key == "stage":
            decisions = quarters
        else:
            decisions = [] if key == "hold" else [0]
        for i in decisions:
            if i >= len(days):
                continue
            if key == "band":
                signal = max(0, i-1)
                ratio = left * stocks[signal] / values[signal]
                target = left * .10 / ratio if ratio > .15 else left
            elif key == "stage":
                target = max(goal, left - (1 - goal) / 4)
            else:
                target = 0. if key == "exit" else goal
            if target >= left - 1e-10:
                continue
            units += (left - target) * stocks[i] / funds[i]
            events.append(dict(day=str(days[i].date()), fraction=left - target))
            left = target
            values[i:] = 1 - weight + left * stocks[i:] + units * funds[i:]
        paths.append(dict(name=name, key=key, events=events, change=float(values[-1] - 1),
                          drawdown=float(1 - (values / np.maximum.accumulate(values)).min()),
                          values=(100 * values).round(4).tolist()))
    return dict(days=[str(d.date()) for d in days], paths=paths, weight=weight,
                funds=" + ".join(dict.fromkeys(r["benchmark"] for r in rows)))


def _lots(group, plan, settings, prices):
    result = []
    worst = {}
    for lot in group.sort_values("buy_date").itertuples():
        # Each estimate is independent. Keep this FY's other gains fixed to isolate the rate effect.
        now = marginal_tax(plan.fy_realised, {lot.bucket: lot.gain}, settings)
        later = marginal_tax(plan.fy_realised, {bucket_for(lot.tax_class, True): lot.gain}, settings)
        saving = max(0., now - later) if lot.gain > 0 and lot.days_to_lt else 0.
        # Compare waiting with actual overlapping returns over a similar number of sessions.
        sessions = max(1, round(lot.days_to_lt * 252 / 365))
        if saving and sessions not in worst:
            returns = prices.pct_change(periods=sessions, fill_method=None).dropna()
            worst[sessions] = max(0., -float(returns.min())) if len(returns) >= 20 else None
        result.append(dict(date=str(lot.buy_date), qty=lot.qty, gain=lot.gain, cost=lot.cost,
                           long_term=lot.long_term, lt_date=str(lot.lt_date) if lot.lt_date else None,
                           tax_now=now, saving=saving, break_even=saving / lot.value if lot.value else 0.,
                           wait_sessions=sessions if saving else None, wait_fall=worst.get(sessions) if saving else None))
    return result


def review(plan, settings, px, profile, others, price_issue=""):
    """Independent of rotation policy and its HOLD/REBALANCE verdict."""
    if plan.nav <= 0 or plan.positions.empty:
        return None
    px = px.loc[:str(plan.as_of)]
    employer = (profile.employer_ticker or "").strip().upper() if profile else ""
    budget = getattr(profile, "stock_budget_pct", 5.) / 100
    decline = getattr(profile, "stock_stress_pct", 50.) / 100
    held = plan.positions.groupby("symbol").value.sum().sort_values(ascending=False)
    companies = [s for s in held.index if held[s] > 0 and (s == employer or settings.assets[s].single_stock)]
    if not companies:
        return None
    # Include the employer even if it has just vested and is smaller than the two largest stocks.
    selected = list(dict.fromkeys(companies[:2] + [s for s in companies if s == employer or settings.assets[s].stock_plan]))
    selected.sort(key=lambda s: (s != employer, not settings.assets[s].stock_plan, -held[s]))
    total = plan.nav + sum(o.value_inr for o in others)
    expenses = getattr(profile, "monthly_expenses_inr", 0)
    liquid = sum(o.value_inr for o in others if o.liquid and o.asset_class in ("cash", "debt"))
    rows = []
    for symbol in selected:
        asset = settings.assets[symbol]
        group = plan.positions.loc[plan.positions.symbol == symbol]
        is_employer = symbol == employer or asset.stock_plan
        usd = asset.currency == "USD"
        benchmark = "SPY" if usd else "NIFTYBEES"
        item = dict(symbol=symbol, employer=is_employer, usd=usd, benchmark=benchmark,
                    qty=float(group.qty.sum()), name=asset.name)
        rows.append(item)
        if price_issue or not group.quoted.all() or symbol not in px:
            item["issue"] = price_issue or "Refresh missing prices before sizing a position."
            continue
        if usd and (plan.usd_inr is None or not isfinite(plan.usd_inr) or plan.usd_inr <= 0):
            item["issue"] = "USD/INR is missing. Refresh prices before comparing scenarios."
            continue
        value = float(held[symbol])
        item.update(_metrics(px, symbol, benchmark))
        sample = px[symbol].tail(item["sessions"] + 1)
        item.update(value=value, price=value / item["qty"], weight=value / plan.nav,
                    trend=plan.ta[symbol].verdict if symbol in plan.ta else None,
                    household=value / total if total > 0 else None, lots=_lots(group, plan, settings, sample),
                    gain=float(group.gain.sum()))
        item["case"] = scenario(plan.nav, [item], budget=budget, decline=decline)
        if (symbol == employer and profile.next_vest_shares > 0
                and (not profile.next_vest_date or str(profile.next_vest_date) > str(plan.as_of))):
            item["vest_case"] = scenario(plan.nav, [item], budget=budget, decline=decline,
                                         vest=profile.next_vest_shares)
        item["replay"] = _replay(px, [item])
    result = dict(rows=rows, nav=plan.nav, budget=budget, decline=decline, window=WINDOW_NOTE,
                  reserve_months=liquid / expenses if expenses > 0 else None,
                  reserve_gap=max(0, 6 * expenses - liquid) if expenses > 0 else None)
    if len(companies) > 1:
        pair = [r for r in rows if r["symbol"] in companies[:2]]
        if all("case" in r for r in pair):
            result["joint"] = scenario(plan.nav, pair, budget=budget, decline=decline)
            result["joint_replay"] = _replay(px, pair)
    return result
