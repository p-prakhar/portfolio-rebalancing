"""Report comparisons use fictional numbers and never need market data."""
import pandas as pd

from pe import reader
from pe.mobile import md_to_html


def test_rolls_compare_the_same_starting_windows_and_keep_missing_data():
    result = {
        "start": "2015-01-01", "end": "2025-01-01", "lump": 1_000_000, "window_years": 3,
        "missing_assets": ["XYZ"],
        "full": {
            "Hold": dict(cagr_after_tax=.09, max_drawdown=-.2, taxes_paid=0, costs=0),
            "A & B": dict(cagr_after_tax=.11, max_drawdown=-.25, taxes_paid=900, costs=150),
        },
        "windows": {"Hold": {"win_rate": None}, "A & B": {"win_rate": .5}},
        "window_detail": {"A & B": [
            dict(start="2015-01-01", end="2018-01-01", excess=-.03),
            dict(start="2016-01-01", end="2019-01-01", excess=.06),
        ]},
    }
    brief = reader.backtest(result, "Hold", {"A & B": "no reliable edge"})
    assert "1 of 1 beat holding" in brief and "₹10,00,000" in brief
    assert "A &amp; B" in brief and "incomplete" in brief
    assert "50.0%" in brief and "-3.00 pts" in brief and "+6.00 pts" in brief
    assert brief.index("2015 – 2018") < brief.index("2016 – 2019")


def test_city_gaps_keep_units_and_missing_quotes():
    quotes = pd.DataFrame([{"city": "one", "24K": 7010}, {"city": "two", "24K": 6970, "22K": 6400}])
    gold = reader.metals(quotes, True, ["missing city"])
    assert "₹40 per g" in gold and "₹6,400" in gold and "unavailable" in gold
    assert "No quotes" in reader.metals(pd.DataFrame(), False, [])
    silver = reader.metals(pd.DataFrame([{"city": "one", "inr_per_kg": 100000}]), False, [])
    assert "₹1,00,000 per kg" in silver and "22K" not in silver


def test_written_pages_open_native_details_without_scripts():
    raw = "# Check\n## Holdings\n<details><summary>ABC <script></summary>\n- one\n</details>\n## Taxes\nNone"
    page = reader.render("Check", "", md_to_html(raw), chapters=True)
    assert '<summary>ABC &lt;script&gt;</summary>' in page and "<script" not in page
    assert page.count("<details") == page.count("</details>") == 3
    assert "__THEME__" not in page and "prefers-reduced-motion" in page
