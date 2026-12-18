-- Verified 17 Dec 2026: the free Twelve Data plan serves XAU/USD quotes and candles. Indices still need a paid plan.
UPDATE instruments SET provider = 'TWELVEDATA', provider_symbol = 'XAU/USD' WHERE symbol = 'XAUUSD';
