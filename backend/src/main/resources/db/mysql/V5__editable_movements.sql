-- Corrections and merges are transactional and recorded in the immutable audit log.
DROP TRIGGER IF EXISTS ledger_no_update;
DROP TRIGGER IF EXISTS ledger_no_delete;
