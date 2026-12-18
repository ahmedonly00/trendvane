-- Forex moves to Twelve Data (the OANDA account type available has no v20 API).
-- Gold and indices stay on OANDA, which is unconfigured, so they show UNAVAILABLE:
-- the free Twelve Data plan does not include them.
ALTER TABLE instruments DROP CONSTRAINT instruments_provider_check;
ALTER TABLE instruments ADD CONSTRAINT instruments_provider_check CHECK (provider IN ('OANDA', 'BINANCE', 'TWELVEDATA'));

UPDATE instruments SET provider = 'TWELVEDATA', provider_symbol = substr(symbol, 1, 3) || '/' || substr(symbol, 4, 3)
WHERE asset_class = 'FX';
