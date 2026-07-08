import json
import os
import sqlite3
import time
from datetime import datetime, timezone
from pathlib import Path

import requests
import yfinance as yf

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DB_PATH = PROJECT_ROOT / "out" / "prism.db"
SERVER_URL = os.getenv("PRISM_SERVER_URL", "http://localhost:8080/api/market-data")
SYMBOLS = ["^NSEI", "RELIANCE.NS", "TCS.NS", "HDFCBANK.NS"]
POLL_INTERVAL_SECONDS = 1
DEFAULT_PRICES = {
    "^NSEI": 25000.0,
    "RELIANCE.NS": 1280.0,
    "TCS.NS": 2050.0,
    "HDFCBANK.NS": 1650.0,
}
LAST_PRICES = dict(DEFAULT_PRICES)


def collect_snapshot():
    payload = {
        "timestamp": datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "nifty": None,
        "symbols": {}
    }

    for symbol in SYMBOLS:
        try:
            ticker = yf.Ticker(symbol)
            hist = ticker.history(period="1d", interval="1m")
            if hist.empty:
                raise ValueError("no history")
            last_close = float(hist["Close"].iloc[-1])
            LAST_PRICES[symbol] = last_close
            if symbol == "^NSEI":
                payload["nifty"] = last_close
            else:
                payload["symbols"][symbol] = last_close
        except Exception as exc:
            fallback_price = LAST_PRICES.get(symbol, DEFAULT_PRICES.get(symbol))
            if symbol == "^NSEI":
                payload["nifty"] = fallback_price
            else:
                payload["symbols"][symbol] = fallback_price
            print(f"using fallback {symbol}={fallback_price} ({exc})")

    if payload["nifty"] is None:
        payload["nifty"] = LAST_PRICES.get("^NSEI", DEFAULT_PRICES["^NSEI"])

    return payload


def ensure_schema(connection):
    connection.execute(
        """
        CREATE TABLE IF NOT EXISTS market_snapshot (
            market_snapshot_id INTEGER PRIMARY KEY AUTOINCREMENT,
            payload TEXT NOT NULL,
            created_at TEXT DEFAULT CURRENT_TIMESTAMP
        )
        """
    )
    connection.execute(
        """
        CREATE TABLE IF NOT EXISTS market_observation (
            observation_id INTEGER PRIMARY KEY AUTOINCREMENT,
            observed_at TEXT NOT NULL,
            symbol TEXT NOT NULL,
            price REAL NOT NULL,
            source TEXT DEFAULT 'live_feed'
        )
        """
    )
    connection.commit()


def persist_snapshot(payload):
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(DB_PATH)
    try:
        ensure_schema(connection)
        connection.execute(
            "INSERT INTO market_snapshot (payload, created_at) VALUES (?, ?)",
            (json.dumps(payload), payload.get("timestamp")),
        )
        for symbol, price in payload.get("symbols", {}).items():
            connection.execute(
                "INSERT INTO market_observation (observed_at, symbol, price, source) VALUES (?, ?, ?, 'live_feed')",
                (payload.get("timestamp"), symbol, float(price)),
            )
        if payload.get("nifty") is not None:
            connection.execute(
                "INSERT INTO market_observation (observed_at, symbol, price, source) VALUES (?, ?, ?, 'live_feed')",
                (payload.get("timestamp"), "^NSEI", float(payload["nifty"])),
            )
        connection.commit()
    finally:
        connection.close()


def main():
    while True:
        try:
            payload = collect_snapshot()
            persist_snapshot(payload)
            response = requests.post(SERVER_URL, json=payload, timeout=5)
            print(f"persisted and sent {payload['timestamp']} -> {response.status_code}")
        except Exception as exc:
            print(f"push failed: {exc}")
        time.sleep(POLL_INTERVAL_SECONDS)


if __name__ == "__main__":
    main()
