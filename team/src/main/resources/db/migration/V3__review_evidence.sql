ALTER TABLE invoice ADD COLUMN extracted_amount numeric(16,2);
ALTER TABLE invoice ADD COLUMN extracted_currency char(3);
ALTER TABLE invoice_event ADD COLUMN fields jsonb;
