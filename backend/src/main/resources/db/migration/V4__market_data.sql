CREATE TABLE candles (
    symbol      text NOT NULL REFERENCES instruments (symbol),
    timeframe   text NOT NULL CHECK (timeframe IN ('M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1', 'W1')),
    open_time   timestamptz NOT NULL,
    open        numeric(20, 10) NOT NULL,
    high        numeric(20, 10) NOT NULL,
    low         numeric(20, 10) NOT NULL,
    close       numeric(20, 10) NOT NULL,
    volume      numeric(30, 8) NOT NULL DEFAULT 0,
    complete    boolean NOT NULL,
    source      text NOT NULL,
    ingested_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (symbol, timeframe, open_time),
    CHECK (low <= LEAST(open, close) AND high >= GREATEST(open, close) AND low > 0)
);
