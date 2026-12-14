-- The legacy 64-byte hash uses up to four characters per byte, including its separator.
ALTER TABLE party.involvedpartyxclassification ALTER COLUMN value TYPE varchar(256);
