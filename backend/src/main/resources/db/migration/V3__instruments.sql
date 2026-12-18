CREATE TABLE instruments (
    symbol          text PRIMARY KEY,
    asset_class     text NOT NULL CHECK (asset_class IN ('FX', 'METAL', 'INDEX', 'CRYPTO', 'STOCK')),
    display_name    text NOT NULL,
    pip_size        numeric(20, 10) NOT NULL CHECK (pip_size > 0),
    price_precision int NOT NULL CHECK (price_precision BETWEEN 0 AND 10),
    contract_size   numeric(20, 4) NOT NULL CHECK (contract_size > 0),
    min_lot         numeric(12, 4) NOT NULL CHECK (min_lot > 0),
    lot_step        numeric(12, 4) NOT NULL CHECK (lot_step > 0),
    max_lot         numeric(12, 4) NOT NULL CHECK (max_lot >= min_lot),
    quote_currency  text NOT NULL,
    provider        text NOT NULL CHECK (provider IN ('OANDA', 'BINANCE')),
    provider_symbol text NOT NULL,
    enabled         boolean NOT NULL DEFAULT true
);

-- Specs follow common retail CFD conventions. Crypto quotes are USDT, treated as USD (documented limitation).
INSERT INTO instruments VALUES
 ('EURUSD', 'FX',     'Euro / US Dollar',           0.0001, 5, 100000, 0.01, 0.01, 50, 'USD', 'OANDA',   'EUR_USD',    true),
 ('GBPUSD', 'FX',     'British Pound / US Dollar',  0.0001, 5, 100000, 0.01, 0.01, 50, 'USD', 'OANDA',   'GBP_USD',    true),
 ('USDJPY', 'FX',     'US Dollar / Japanese Yen',   0.01,   3, 100000, 0.01, 0.01, 50, 'JPY', 'OANDA',   'USD_JPY',    true),
 ('AUDUSD', 'FX',     'Australian Dollar / US Dollar', 0.0001, 5, 100000, 0.01, 0.01, 50, 'USD', 'OANDA', 'AUD_USD',   true),
 ('USDCAD', 'FX',     'US Dollar / Canadian Dollar', 0.0001, 5, 100000, 0.01, 0.01, 50, 'CAD', 'OANDA',  'USD_CAD',    true),
 ('USDCHF', 'FX',     'US Dollar / Swiss Franc',    0.0001, 5, 100000, 0.01, 0.01, 50, 'CHF', 'OANDA',   'USD_CHF',    true),
 ('NZDUSD', 'FX',     'New Zealand Dollar / US Dollar', 0.0001, 5, 100000, 0.01, 0.01, 50, 'USD', 'OANDA', 'NZD_USD',  true),
 ('XAUUSD', 'METAL',  'Gold / US Dollar',           0.01,   2, 100,    0.01, 0.01, 50, 'USD', 'OANDA',   'XAU_USD',    true),
 ('US30',   'INDEX',  'US Wall Street 30',          1,      1, 1,      0.1,  0.1,  100, 'USD', 'OANDA',  'US30_USD',   true),
 ('NAS100', 'INDEX',  'US Nasdaq 100',              1,      1, 1,      0.1,  0.1,  100, 'USD', 'OANDA',  'NAS100_USD', true),
 ('SPX500', 'INDEX',  'US S&P 500',                 0.1,    1, 1,      0.1,  0.1,  100, 'USD', 'OANDA',  'SPX500_USD', true),
 ('BTCUSD', 'CRYPTO', 'Bitcoin / US Dollar (USDT)', 0.01,   2, 1,      0.001, 0.001, 10, 'USD', 'BINANCE', 'BTCUSDT',   true),
 ('ETHUSD', 'CRYPTO', 'Ether / US Dollar (USDT)',   0.01,   2, 1,      0.001, 0.001, 100, 'USD', 'BINANCE', 'ETHUSDT',  true);
