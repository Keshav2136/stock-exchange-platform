"""Offline tests for quant.market_data (mocked Yahoo, env-only Angel stub).

Run from python-quant/:  python3 -m unittest discover -s tests -v
No network, no keys, no personal data.
"""

import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from quant.market_data import (  # noqa: E402
    AngelOneAdapter,
    MarketDataError,
    YahooFinanceFetcher,
    normalize_symbol,
)

CANNED_CHART = {
    "chart": {
        "error": None,
        "result": [
            {
                "meta": {
                    "symbol": "RELIANCE.NS",
                    "currency": "INR",
                    "regularMarketPrice": 2985.5,
                    "chartPreviousClose": 2950.0,
                    "regularMarketDayHigh": 3001.0,
                    "regularMarketDayLow": 2940.25,
                    "regularMarketVolume": 1234567,
                    "regularMarketTime": 1765900000,
                },
                "timestamp": [1765800000, 1765886400],
                "indicators": {
                    "quote": [
                        {
                            "open": [2900.0, 2950.0],
                            "high": [2960.0, 3001.0],
                            "low": [2890.0, 2940.25],
                            "close": [2950.0, None],
                            "volume": [900000, 1234567],
                        }
                    ]
                },
            }
        ],
    }
}


def fake_opener_factory(payload):
    calls = []

    def opener(url, timeout):
        calls.append((url, timeout))
        return json.dumps(payload).encode("utf-8")

    return opener, calls


class TestNormalizeSymbol(unittest.TestCase):
    def test_nse_default(self):
        self.assertEqual(normalize_symbol("reliance"), "RELIANCE.NS")

    def test_bse_suffix(self):
        self.assertEqual(normalize_symbol("RELIANCE", "BSE"), "RELIANCE.BO")

    def test_suffix_passthrough(self):
        self.assertEqual(normalize_symbol("tcs.ns"), "TCS.NS")
        self.assertEqual(normalize_symbol("TCS.BO", "NSE"), "TCS.BO")

    def test_rejects_empty_and_bad_exchange(self):
        with self.assertRaises(ValueError):
            normalize_symbol("  ")
        with self.assertRaises(ValueError):
            normalize_symbol("RELIANCE", "NYSE")


class TestYahooFetcherOffline(unittest.TestCase):
    def test_fetch_quote_parses_meta(self):
        opener, calls = fake_opener_factory(CANNED_CHART)
        quote = YahooFinanceFetcher(opener=opener).fetch_quote("RELIANCE")
        self.assertEqual(quote.symbol, "RELIANCE.NS")
        self.assertEqual(quote.exchange, "NSE")
        self.assertEqual(quote.price, 2985.5)
        self.assertEqual(quote.currency, "INR")
        self.assertTrue(quote.delayed)
        self.assertAlmostEqual(quote.change, 35.5)
        self.assertAlmostEqual(quote.change_pct, 100.0 * 35.5 / 2950.0)
        self.assertIn("RELIANCE.NS", calls[0][0])

    def test_fetch_history_and_closes_skip_nulls(self):
        opener, _ = fake_opener_factory(CANNED_CHART)
        fetcher = YahooFinanceFetcher(opener=opener)
        bars = fetcher.fetch_history("RELIANCE", range_="1mo")
        self.assertEqual(len(bars), 2)
        self.assertEqual(bars[0].close, 2950.0)
        self.assertIsNone(bars[1].close)
        self.assertEqual(fetcher.fetch_closes("RELIANCE"), [2950.0])

    def test_yahoo_error_payload_raises(self):
        payload = {"chart": {"error": {"description": "Not Found"}, "result": None}}
        opener, _ = fake_opener_factory(payload)
        with self.assertRaises(MarketDataError):
            YahooFinanceFetcher(opener=opener).fetch_quote("NOPE")

    def test_non_json_raises(self):
        fetcher = YahooFinanceFetcher(opener=lambda url, timeout: b"<html>")
        with self.assertRaises(MarketDataError):
            fetcher.fetch_quote("RELIANCE")


class TestAngelOneStub(unittest.TestCase):
    def test_unconfigured_reports_missing_without_secrets(self):
        adapter = AngelOneAdapter(env={})
        self.assertFalse(adapter.is_configured())
        self.assertIn("ANGEL_ONE_API_KEY", adapter.missing())
        with self.assertRaises(MarketDataError):
            adapter.fetch_quote("RELIANCE")

    def test_configured_stub_still_not_live(self):
        env = {
            "ANGEL_ONE_API_KEY": "test-key",
            "ANGEL_ONE_CLIENT_CODE": "TEST000",
            "ANGEL_ONE_MPIN": "0000",
            "ANGEL_ONE_TOTP_SECRET": "TESTSECRET",
        }
        adapter = AngelOneAdapter(env=env)
        self.assertTrue(adapter.is_configured())
        with self.assertRaises(NotImplementedError):
            adapter.fetch_quote("RELIANCE")

    def test_quote_payload_shape_has_no_secrets(self):
        payload = AngelOneAdapter.quote_payload("NSE", "RELIANCE-EQ", "2885")
        self.assertEqual(payload["exchangeTokens"], {"NSE": ["2885"]})
        self.assertNotIn("api", json.dumps(payload).lower().replace("capital", ""))
        with self.assertRaises(ValueError):
            AngelOneAdapter.quote_payload("NYSE", "AAPL", "1")


if __name__ == "__main__":
    unittest.main()
