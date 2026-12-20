"""Fictional exports and a local AMFI response. No broker accounts, holdings or internet required."""
import json
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from openpyxl import Workbook

from pe import anyimport, mobile
from pe.config import load_holdings, load_settings, register_assets

NAV = """Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date
Open Ended Schemes(Equity Scheme - Flexi Cap Fund)
Example Mutual Fund
900001;INF000000010;-;Example Flexi Cap Fund;Direct Plan;Growth Option;51.1;10-Dec-2026
900002;INF000000011;-;Example Flexi Cap Fund;Regular Plan;Growth Option;49.1;10-Dec-2026
900003;INF000000012;INF000000013;Example Flexi Cap Fund;Direct Plan;IDCW;41.2;10-Dec-2026
Open Ended Schemes(Debt Scheme - Liquid Fund)
900004;INF000000014;-;Example Liquid Fund - Direct Plan - Growth;99;10-Dec-2026
"""


class GrowwTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for key, path in {"ROOT": self.root, "CONFIG": self.root / "config", "STATE": self.root / "state",
                          "HOLDINGS": self.root / "config/holdings.yaml", "PENDING": self.root / "state/pending.json",
                          "LAST": self.root / "state/last.json", "APP_STATE": self.root / "state/app.json",
                          "REPORTS": self.root / "reports"}.items():
            self.enterContext(patch.object(mobile, key, path))
        self.enterContext(patch("pe.profile.ROOT", self.root))
        self.enterContext(patch("pe.profile.PROFILE_PATH", self.root / "config/profile.yaml"))
        self.enterContext(patch("pe.config.ROOT", self.root))
        self.enterContext(patch("pe.mf.CACHE", self.root / "cache"))
        self.root.joinpath("cache").mkdir()
        self.root.joinpath("cache/amfi-nav.txt").write_text(NAV)
        self.root.joinpath("config").mkdir()
        shutil.copyfile(Path(__file__).resolve().parents[1] / "config/settings.yaml", mobile.CONFIG / "settings.yaml")
        self.path = self.root / "export.csv"

    def ok(self, result):
        obj = json.loads(result)
        self.assertTrue(obj["ok"], obj)
        return obj["data"]

    def preview(self, **options):
        return self.ok(mobile.import_preview({"paths": [str(self.path)], **options}))

    def workbook(self):
        self.path = self.root / "holdings.xlsx"
        book = Workbook()
        book.active.append(["Summary"])
        sheet = book.create_sheet("Mutual Fund Holdings")
        sheet.append(["Groww", "Mutual Funds"])
        sheet.append(["Folio No.", "Scheme Name", "ISIN", "No. of Units", "Invested Value (INR)", "Current Value", "NAV"])
        sheet.append(["private-folio", "Example Growth", "INF000000010", 100.125, "₹1,02,330.50", 105000, 1150])
        sheet.append(["second", "Example Liquid Fund Direct Growth", None, 10.05, 920, 990, 98.5])
        sheet.append([None, "Grand Total", None, 110.175, 103250.5, 105990, None])
        book.save(self.path)

    def test_excel_holding_preview_commit_reimport_and_registration(self):
        self.workbook()
        self.assertEqual(self.preview()["needs"], ["approx_date"])
        self.assertFalse(mobile.PENDING.exists())
        preview = self.preview(approx_date="2024-08-10")
        self.assertFalse(mobile.HOLDINGS.exists())
        self.assertEqual((preview["kind"], preview["lots"]), ("groww_mf", 2))
        self.assertEqual(preview["by_symbol"][0]["qty"], 100.125)
        self.assertAlmostEqual(preview["total_cost"], 103250.5)
        self.assertTrue(preview["warnings"] and preview["estimated"])
        self.assertNotIn("private-folio", mobile.PENDING.read_text())
        self.ok(mobile.import_commit())
        self.assertEqual(self.preview(approx_date="2024-08-10")["replaces"], ["MF900001", "MF900004"])
        self.ok(mobile.import_commit())
        holdings = load_holdings(mobile.HOLDINGS, apply_actions=False)
        self.assertEqual(len(holdings.lots), 2)
        settings = load_settings()
        register_assets(settings, holdings)
        equity, debt = settings.assets["MF900001"], settings.assets["MF900004"]
        self.assertEqual((equity.ticker, equity.venue, equity.instrument, equity.broker),
                         ("MFAPI:900001", "mutual_fund", "fund", "Groww"))
        self.assertFalse(equity.single_stock)
        self.assertEqual((debt.sleeve, debt.tax_class), ("cash", "in_debt"))
        lot = self.ok(mobile.holdings())["lots"][0]
        self.assertTrue(lot["estimated"])
        corrected = self.ok(mobile.update_lot(0, {"symbol": lot["symbol"], "qty": lot["qty"], "price": lot["price"],
                                                  "buy_date": "2024-01-24"}))["lots"][0]
        self.assertFalse(corrected["estimated"])
        self.assertEqual(corrected["cost"], lot["cost"])

    def test_amfi_asset_classes_for_index_and_fund_of_funds(self):
        with (self.root / "cache/amfi-nav.txt").open("a") as out:
            out.write("""Open Ended Schemes(Index Funds - Debt Funds)
900005;-;-;Example Debt Index Fund;Direct Plan;Growth;105;10-Dec-2026
Open Ended Schemes(Other Scheme - FoF Overseas)
900006;-;-;Example World Fund;Direct Plan;Growth;90;10-Dec-2026
Open Ended Schemes(Other Scheme - FoF Domestic)
900007;-;-;Example Gold ETF FoF;Direct Plan;Growth;105;10-Dec-2026
""")
        self.path.write_text("Fund Name,Type,Units,Invested Value,AMFI Code,NAV Date\n"
                             "Example Debt Index Fund,Debt,1.1,100,900005,2026-10-01\n"
                             "Example World Fund,Equity,2.5,250,900006,2026-10-01\n"
                             "Example Gold ETF FoF,Gold,8,800,900007,2026-10-01\n")
        self.assertEqual(self.preview()["needs"], ["approx_date"])
        self.assertEqual(self.preview(approx_date="2025-10-01")["lots"], 3)
        self.ok(mobile.import_commit())
        self.assertEqual({k: v["sleeve"] for k, v in mobile._doc()["assets"].items()},
                         {"MF900005": "bonds", "MF900006": "global_equity", "MF900007": "gold"})

    def test_history_fifo_per_folio_and_duplicate_order_ids(self):
        self.path.write_text(
            "Mutual funds order history\n"
            "Scheme Name,Folio No,AMFI Code,Order Date,Transaction Type,Units,NAV,Order Status,Order ID\n"
            "Example,B,900001,03/05/2024,Redemption,2.25,89,Completed,4\n"
            "Example,A,900001,05/01/2024,SIP,10.125,40,Successful,1\n"
            "Example,B,900001,12/02/2024,Purchase,3.25,50,Success,2\n"
            "Example,B,900001,13/03/2024,Buy,1,70,Executed,3\n"
            "Example,B,900001,13/03/2024,Buy,1,70,Executed,3\n"
            "Example,A,900001,12/01/2024,SIP,,,Failed,5\n")
        result = self.preview()
        self.assertEqual(result["lots"], 3)
        self.assertEqual(result["total_cost"], 525)
        self.assertEqual(result["by_symbol"][0]["qty"], 12.125)
        self.assertTrue(result["warnings"])
        self.ok(mobile.import_commit())
        lots = self.ok(mobile.holdings())["lots"]
        self.assertEqual([(l["qty"], l["buy_date"]) for l in lots],
                         [(10.125, "2024-01-05"), (1, "2024-02-12"), (1, "2024-03-13")])

    def test_ambiguous_name_requires_selection_and_does_not_overwrite_other_sources(self):
        mobile._write_doc({"cash_inr": 100, "lots": [{"symbol": "MF900002", "buy_date": "2023-05-12", "price": 30, "qty": 5}]})
        self.path.write_text("Fund Name,Units,Average NAV,Purchase Date\nExample Flexi Cap Fund,2.5,77,2025-05-02\n")
        q = self.preview()
        self.assertEqual(q["needs"], ["fund_matches"])
        self.assertEqual(len(q["matches"][0]["candidates"]), 3)
        self.assertFalse(mobile.PENDING.exists())
        self.assertEqual(self.ok(mobile.search_groww_funds("INF000000013"))[0]["code"], "900003")
        result = self.preview(fund_0="900002")
        self.assertEqual(result["replaces"], [])
        self.assertTrue(result["warnings"])
        self.assertIn("Regular Plan", result["by_symbol"][0]["name"])
        self.ok(mobile.import_commit())
        self.preview(fund_0="900002")
        self.ok(mobile.import_commit())
        self.assertEqual(len(mobile._doc()["lots"]), 2)
        self.path.write_text("Scheme,Units,Amount,Transaction type,Transaction date,ISIN\n"
                             "Example,2.5,192.5,Purchase,2025-05-02,INF000000011\n"
                             "Example,2.5,200,Redeem,2025-06-03,INF000000011\n")
        self.assertEqual(self.preview()["replaces"], ["MF900002"])
        self.ok(mobile.import_commit())
        self.assertEqual([l["qty"] for l in mobile._doc()["lots"]], [5])
        self.assertEqual(mobile._doc()["cash_inr"], 100)

    def test_invalid_reports_clear_pending_and_never_become_stocks(self):
        self.path.write_text("Fund Name,Units,Amount Invested,Purchase Date\nExample Liquid Fund Direct Growth,15,990,2025-01-28\n")
        self.assertEqual(self.preview()["lots"], 1)
        for text in (
            "Scheme Name,Units,NAV,Current Value\nExample,15,99,1485",
            "Fund Name,Units,Invested,ISIN\nExample,15,900,INF123456789",
            "Fund Name,Units,Invested,AMFI Code\nExample,15,900,../bad",
            "Fund Name,Units,Invested,AMFI Code\nExample Regular Growth,15,900,900001",
            "Fund Name,Units,Invested,AMFI Code\nExample,NaN,900,900001",
            "Fund Name,Units,Order Type,Order Date,AMFI Code,NAV\nExample,10,Redeem,2025-01-28,900001,45",
            "Fund Name,Units,Order Type,Order Date,AMFI Code,NAV\nExample,10,SIP,,900001,45",
        ):
            with self.subTest(text=text):
                self.path.write_text(text)
                self.assertEqual(anyimport.detect(str(self.path)), "groww_mf")
                response = json.loads(mobile.import_preview({"paths": [str(self.path)], "approx_date": "2023-04-01"}))
                self.assertEqual(response["kind"], "invalid")
                self.assertFalse(mobile.PENDING.exists())
        self.assertFalse(mobile.HOLDINGS.exists())

    def test_stocks_still_use_normal_import(self):
        self.path.write_text("Stock Name,Symbol,Type,Quantity,Value,Execution date and time,Order status\n"
                             "Example,EXAMPLE,BUY,2,700,25-08-2024 10:15 AM,Executed\n")
        self.assertEqual(self.preview()["kind"], "tradebook")
        response = json.loads(mobile.import_preview({"paths": [str(self.path)], "source": "groww_mf"}))
        self.assertEqual(response["kind"], "unknown_file")
        self.assertFalse(mobile.PENDING.exists())

    def test_password_protected_excel_and_cleanup(self):
        from msoffcrypto.format.ooxml import OOXMLFile
        self.workbook()
        plain = self.path
        self.path = self.root / "protected.xlsx"
        password = "example-test-only"
        with plain.open("rb") as src, self.path.open("wb") as dest:
            OOXMLFile(src).encrypt(password, dest)
        plain.unlink()
        with patch("tempfile.tempdir", str(self.root)):
            self.assertEqual(self.preview()["needs"], ["password"])
            self.assertEqual(self.preview(password="wrong")["needs"], ["password"])
            self.assertEqual(self.preview(password=password)["needs"], ["approx_date"])
            self.assertEqual(self.preview(password=password, approx_date="2024-08-10")["lots"], 2)
        self.assertNotIn(password, mobile.PENDING.read_text())
        self.assertEqual(list(self.root.rglob("*.xlsx")), [self.path])
        self.ok(mobile.discard_import())
        self.assertFalse(mobile.PENDING.exists())
        self.assertFalse(mobile.HOLDINGS.exists())
