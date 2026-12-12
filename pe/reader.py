"""Offline, script-free comparisons for the Android report reader."""
from html import escape
from math import isfinite
from pathlib import Path


def theme():
    return Path(__file__).with_name("report_theme.html").read_text()


def render(title, brief, report, chapters=False):
    template = Path(__file__).with_name("reader.html").read_text()
    if chapters:
        intro, *sections = report.split("<h2>")
        parts = [f'<div class="copy">{intro}</div>']
        for section in sections:
            heading, _, content = section.partition("</h2>")
            parts.append(f'<details class="group"><summary>{heading}</summary><div class="copy">{content}</div></details>')
        appendix = "".join(parts)
    else:
        appendix = ('<details class="appendix"><summary>Full report, tables and assumptions</summary>'
                    f'<div class="copy">{report}</div></details>')
    return template.replace("__THEME__", theme()).replace("__TITLE__", escape(title)).replace("__BODY__", brief + appendix)


def _money(x):
    digits = str(round(abs(x)))
    left, tail = digits[:-3], digits[-3:]
    while left:
        left, tail = left[:-2], left[-2:] + "," + tail
    return ("−" if x < 0 else "") + "₹" + tail


def _pct(x):
    return "—" if x is None or not isfinite(x) else f"{x:.1%}"


def _sky(label, headline, body):
    return (f'<header class="sky"><div class="mast"><span class="kicker">{escape(label)}</span>'
            '<span aria-hidden="true" class="sun"><i></i><b></b></span></div>'
            f'<h1>{escape(headline)}</h1><p>{escape(body)}</p></header>')


def _pairs(*pairs):
    return '<dl>' + ''.join(f'<div><dt>{escape(k)}</dt><dd>{escape(str(v))}</dd></div>'
                             for k, v in pairs if v != "") + '</dl>'


def _row(name, values, content, note=""):
    metrics = "".join(f'<strong data-metric="{i}">{escape(v)}</strong>' for i, v in enumerate(values))
    subtitle = f'<small>{escape(note)}</small>' if note else ""
    return (f'<details class="row"><summary><span>{escape(name)}{subtitle}</span>{metrics}</summary>'
            f'{content}</details>')


def _switch(labels, notes, content):
    radios = "".join(f'<input type="radio" name="metric" aria-label="{escape(label)}" id="m{i}"'
                     f'{" checked" if not i else ""}>' for i, label in enumerate(labels))
    tabs = "".join(f'<label for="m{i}">{escape(label)}</label>' for i, label in enumerate(labels))
    hints = "".join(f'<p class="note" data-metric="{i}">{escape(note)}</p>' for i, note in enumerate(notes))
    return (f'<section class="lens">{radios}<div class="switch">{tabs}</div>'
            f'<div class="list">{hints}{content}</div></section>')


def _bar(fraction):
    return f'<div class="measure" aria-hidden="true"><span style="width:{min(1, max(0, fraction)):.2%}"></span></div>'


def backtest(result, base, verdicts):
    full, windows = result["full"], result["windows"]
    reference = full[base]
    cagr = reference["cagr_after_tax"]
    tested = [n for n in full if n != base and isfinite(full[n]["cagr_after_tax"])]
    beat = sum(full[n]["cagr_after_tax"] > cagr for n in tested)
    title = f"{beat} of {len(tested)} beat holding." if tested and isfinite(cagr) else "Compare with holding."
    lead = _sky(f'{result["start"]} – {result["end"]}', title,
                f'Starting with {_money(result["lump"])} in a Nifty ETF, holding returned {_pct(cagr)} a year after tax. '
                'Would a different starting year have changed the result?')
    lead += '<h2>Test the trade-off</h2>'
    rows = []
    for name, entry in full.items():
        w = windows[name]
        details = _pairs(("After-tax annual return", _pct(entry["cagr_after_tax"])),
                         ("Largest fall", _pct(entry["max_drawdown"])),
                         ("Taxes paid", _money(entry["taxes_paid"])), ("Costs", _money(entry["costs"])))
        if name != base:
            periods = result["window_detail"][name]
            if periods:
                ticks = ''.join(f'<i class="{"up" if r["excess"] > 0 else "down" if r["excess"] < 0 else ""}"></i>'
                                for r in periods)
                details += (f'<b>Annual gap vs holding</b><div class="band" aria-hidden="true">{ticks}</div>'
                            '<small>One mark per overlapping window, oldest first. Positive means ahead.</small>')
                details += _pairs(*[(f'{r["start"][:4]} – {r["end"][:4]}',
                                     f'{r["excess"] * 100:+.2f} pts' if isfinite(r["excess"]) else "—") for r in periods])
            else:
                details += '<p class="note">Too little history for a full rolling window.</p>'
        rows.append(_row("Hold Nifty" if name == base else name,
                         [_pct(entry["cagr_after_tax"]), _pct(entry["max_drawdown"]),
                          "—" if name == base else _pct(w["win_rate"])], details,
                         verdicts.get(name, "Baseline").capitalize()))
    if result["missing_assets"]:
        lead += '<p class="notice">Some histories are incomplete. See the full report for affected assets.</p>'
    return lead + _switch(["Return", "Worst fall", "Wins"],
                          ["Annualised after-tax return. Open a strategy to see its costs and each rolling period.",
                           "Largest peak-to-trough fall in the simulation. Compare each fall with holding Nifty.",
                           f'Share of overlapping {result["window_years"]}-year windows ahead of Nifty. '
                           'These windows share history. A win rate is not a forecast.'],
                          '<div class="group">' + "".join(rows) + '</div>')


def assets(u):
    rows = u["rows"]
    eq = u["equity"].irr
    scenarios = ["base", "bear", "bull"]
    lead = _sky(f'{len(rows)} assets · {u["years"]} years', "What if markets turn?",
                f'The Nifty ETF model goes from {_pct(eq["base"])} a year in the base case to {_pct(eq["bear"])} '
                'in the bear case. Try the same switch for an asset you own.')
    groups = []
    for group in dict.fromkeys(r.group for r in rows):
        items = [r for r in rows if r.group == group]
        lines = []
        for r in sorted(items, key=lambda r: r.irr["base"] if isfinite(r.irr["base"]) else -float("inf"), reverse=True):
            detail = _pairs(*[(s.title() + " case", _pct(r.irr[s])) for s in scenarios],
                            ("Round-trip cost", _pct(r.round_trip)), ("Liquidity", r.liquidity),
                            ("Minimum", _money(r.min_ticket) if r.min_ticket else "—"),
                            ("Access", r.eligible), ("In turbulence", r.turbulence))
            lines.append(_row(r.name, [_pct(r.irr[s]) for s in scenarios], detail))
        groups.append(f'<details class="group"><summary>{escape(group)} <small>{len(items)}</small></summary>'
                      + "".join(lines) + "</details>")
    return lead + '<h2>Compare scenarios</h2>' + _switch(
        ["Base", "Bear", "Bull"],
        [f'{s.title()} case · Nifty {_pct(eq[s])} a year. Modelled annual returns after costs and tax. '
         'Open a group, then an asset to check access and liquidity.' for s in scenarios], "".join(groups))


def metals(frame, gold, errors):
    field, metal, unit = ("24K", "24K gold", "g") if gold else ("inr_per_kg", "Silver", "kg")
    quotes = frame.dropna(subset=[field]).sort_values(field) if not frame.empty else frame
    if quotes.empty:
        return _sky(metal, "No quotes came through.", "Open the report below for the source errors. Try again later.")
    low, high = quotes.iloc[0], quotes.iloc[-1]
    spread = high[field] - low[field]
    head = _sky(f"{metal} · {len(quotes)} cities", f'{_money(spread)} per {unit}',
                f'The gap between the lowest and highest quotes. {low.city.title()} is at {_money(low[field])} '
                f'per {unit}. Compare the final bill including taxes and making charges.')
    if errors:
        head += '<p class="notice">Some quotes were unavailable. The full report lists the missing data.</p>'
    rows = []
    for _, r in quotes.iterrows():
        diff = r[field] - low[field]
        values = [_money(r[field]), _money(diff)]
        other = r.get("22K")
        pairs = [(f"Above lowest per {unit}", _money(diff))]
        if gold:
            pairs.append(("22K per g", _money(other) if other is not None and isfinite(other) else "—"))
        rows.append(_row(r.city.title(), values, _pairs(*pairs)))
    return head + '<h2>City quotes</h2>' + _switch([f"Price / {unit}", "Gap"],
        [f"{metal} per {unit}, before tax and making charges.", f"Extra per {unit} over the lowest available quote."],
        '<div class="group">' + "".join(rows) + '</div>')


def risk(assessment, drills, asof):
    flags = [f["name"] for f in assessment["families"] if f["points"] > 0]
    body = "Active signals include " + ", ".join(flags) + "." if flags else "No signals are currently active."
    head = _sky(f"Market close · {asof}", f'Level {assessment["level"]} · {assessment["label"].title()}',
                body + " The drills below simulate two possible exits. No orders are placed.")
    panels = []
    for i, d in enumerate(drills):
        share = d["sold"] / d["nav"] if d["nav"] else 0
        panel = (f'<div class="drill" data-metric="{i}"><small>Simulated sale</small><strong>{_money(d["sold"])}</strong>'
                 f'<small>{_pct(share)} of the portfolio</small>{_bar(share)}'
                 + _pairs(("Estimated tax", _money(d["tax"])), ("Fees", _money(d["cost"])),
                          ("Break-even fall", _pct(d["breakeven_fall"]) if d["sold"] else "—")) + "</div>")
        panels.append(panel)
    return head + '<h2>What could an exit cost?</h2>' + _switch(
        ["2 · Elevated", "3 · Crisis"],
        ["The break-even fall covers tax and the estimated cost of selling and buying back."] * 2,
        '<div class="group">' + "".join(panels) + '</div>')


def check(plan, missing, stale):
    costs = sum(t.cost for t in plan.trades)
    if missing or stale:
        why = (f"Missing quotes for {', '.join(missing)}. " if missing else "") + ("Prices are over a week old. " if stale else "")
        title, advice = "Check prices first.", why + "Refresh prices before relying on the amounts below."
    elif plan.trades:
        title, advice = f"{_money(costs)} in fees", "Before you act, compare the estimated trading costs with the change in tax. Review the reasons for each proposed trade below."
    elif plan.deferred or plan.blocked:
        title, advice = "Some moves can wait.", str((plan.deferred or plan.blocked)[0])
    else:
        title, advice = "No trades this time.", "The planner found no trades. Use this check to review your holdings and tax position."
    return (_sky(f"Market close · {plan.as_of}", title, advice) + '<h2>What changes?</h2><div class="group">'
            + _pairs(("Portfolio value", _money(plan.nav)), ("Estimated fees", _money(costs)),
                     ("Tax before plan", _money(plan.tax_before)), ("Tax after plan", _money(plan.tax_after))) + "</div>")
