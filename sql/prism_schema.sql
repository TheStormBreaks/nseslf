CREATE TABLE IF NOT EXISTS clearing_member (
    member_id TEXT PRIMARY KEY,
    cash REAL DEFAULT 0,
    bank_guarantees REAL DEFAULT 0,
    fdr REAL DEFAULT 0,
    government_securities REAL DEFAULT 0,
    initial_margin REAL DEFAULT 0,
    extreme_loss_margin REAL DEFAULT 0,
    disablement_count INTEGER DEFAULT 0
);

CREATE TABLE IF NOT EXISTS position_snapshot (
    position_id INTEGER PRIMARY KEY AUTOINCREMENT,
    member_id TEXT,
    symbol TEXT,
    quantity REAL,
    price REAL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS penalty_event (
    penalty_id INTEGER PRIMARY KEY AUTOINCREMENT,
    member_id TEXT,
    violation_type TEXT,
    penalty_amount REAL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS market_snapshot (
    market_snapshot_id INTEGER PRIMARY KEY AUTOINCREMENT,
    payload TEXT NOT NULL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS market_observation (
    observation_id INTEGER PRIMARY KEY AUTOINCREMENT,
    observed_at TEXT NOT NULL,
    symbol TEXT NOT NULL,
    price REAL NOT NULL,
    source TEXT DEFAULT 'live_feed'
);
