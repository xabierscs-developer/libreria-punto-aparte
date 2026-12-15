CREATE TABLE app_write_lock (id INT PRIMARY KEY);
INSERT INTO app_write_lock VALUES (1);

CREATE TABLE customer (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 code VARCHAR(40) COLLATE utf8mb4_bin NOT NULL UNIQUE,
 name VARCHAR(200) NOT NULL, phone VARCHAR(30), document VARCHAR(30) UNIQUE,
 notes TEXT, search_text TEXT NOT NULL,
 active INT NOT NULL DEFAULT 1 CHECK(active IN (0,1)),
 created_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')),
 updated_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')),
 version BIGINT NOT NULL DEFAULT 0,
 INDEX ix_customer_phone(phone), INDEX ix_customer_active_name(active,name)
);
CREATE TABLE customer_balance (
 customer_id BIGINT PRIMARY KEY,
 balance_cents BIGINT NOT NULL DEFAULT 0 CHECK(balance_cents>=0),
 version BIGINT NOT NULL DEFAULT 0, last_entry_at VARCHAR(30),
 updated_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')),
 FOREIGN KEY(customer_id) REFERENCES customer(id)
);
CREATE TRIGGER customer_balance_init AFTER INSERT ON customer FOR EACH ROW
 INSERT INTO customer_balance(customer_id) VALUES (NEW.id);

CREATE TABLE ledger_entry (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, customer_id BIGINT NOT NULL,
 type VARCHAR(16) NOT NULL CHECK(type IN ('TOPUP','SPEND','REFUND','ADJUST','REVERSAL')),
 amount_cents BIGINT NOT NULL CHECK(amount_cents<>0),
 balance_after_cents BIGINT NOT NULL CHECK(balance_after_cents>=0),
 idempotency_key VARCHAR(36) NOT NULL UNIQUE, reverses_entry_id BIGINT UNIQUE,
 note TEXT, import_job_id VARCHAR(36),
 source VARCHAR(16) NOT NULL DEFAULT 'UI' CHECK(source IN ('UI','IMPORT','SYSTEM')),
 actor_login VARCHAR(200) NOT NULL, actor_name VARCHAR(200) NOT NULL,
 created_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')),
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 FOREIGN KEY(reverses_entry_id) REFERENCES ledger_entry(id),
 CHECK((type='TOPUP' AND amount_cents>0) OR (type IN ('SPEND','REFUND') AND amount_cents<0) OR type IN ('ADJUST','REVERSAL')),
 CHECK(type NOT IN ('ADJUST','REVERSAL','REFUND') OR LENGTH(TRIM(COALESCE(note,'')))>0),
 CHECK((type='REVERSAL')=(reverses_entry_id IS NOT NULL)),
 INDEX ix_ledger_customer_date(customer_id,created_at), INDEX ix_ledger_date_type(created_at,type)
);
DELIMITER //
CREATE TRIGGER ledger_no_update BEFORE UPDATE ON ledger_entry FOR EACH ROW
BEGIN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='ledger_entry es append-only'; END//
CREATE TRIGGER ledger_no_delete BEFORE DELETE ON ledger_entry FOR EACH ROW
BEGIN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='ledger_entry es append-only'; END//
CREATE TRIGGER ledger_reversal_rules BEFORE INSERT ON ledger_entry FOR EACH ROW
BEGIN
 IF NEW.reverses_entry_id IS NOT NULL THEN
  IF (SELECT type FROM ledger_entry WHERE id=NEW.reverses_entry_id)='REVERSAL' THEN
   SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='no se puede anular una anulacion';
  END IF;
  IF (SELECT customer_id FROM ledger_entry WHERE id=NEW.reverses_entry_id)<>NEW.customer_id THEN
   SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='la anulacion debe ser del mismo cliente';
  END IF;
 END IF;
END//
DELIMITER ;
CREATE VIEW v_ledger_effective AS SELECT e.*, CASE WHEN e.type='REVERSAL' THEN o.type ELSE e.type END AS effective_type
 FROM ledger_entry e LEFT JOIN ledger_entry o ON o.id=e.reverses_entry_id;

CREATE TABLE audit_log (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')),
 action VARCHAR(100) NOT NULL, entity VARCHAR(100) NOT NULL, entity_id VARCHAR(200),
 old_value LONGTEXT, new_value LONGTEXT, actor_login VARCHAR(200) NOT NULL, actor_name VARCHAR(200) NOT NULL, host VARCHAR(200),
 INDEX ix_audit_entity(entity,entity_id,at), INDEX ix_audit_at(at)
);
CREATE TRIGGER audit_no_update BEFORE UPDATE ON audit_log FOR EACH ROW
 SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='audit_log es append-only';
CREATE TRIGGER audit_no_delete BEFORE DELETE ON audit_log FOR EACH ROW
 SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='audit_log es append-only';

CREATE TABLE app_setting (
 `key` VARCHAR(100) PRIMARY KEY, value TEXT NOT NULL,
 updated_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z'))
);
INSERT INTO app_setting(`key`,value) VALUES
 ('business_name','Papelería'),('ticket_footer','Gracias por su compra'),('low_balance_cents','500'),
 ('inactive_days','90'),('pin_hash',''),('pin_failed_count','0'),('pin_locked_until',''),
 ('backup_enabled','false'),('backup_dir',''),('last_backup_at','');

CREATE TABLE import_job (
 id VARCHAR(36) PRIMARY KEY, kind VARCHAR(16) NOT NULL CHECK(kind IN ('CUSTOMERS','MOVEMENTS')),
 file_name TEXT NOT NULL, file_sha256 VARCHAR(64) NOT NULL,
 status VARCHAR(16) NOT NULL CHECK(status IN ('VALIDATED','EXECUTED','FAILED','DISCARDED')),
 total_rows INT, ok_rows INT, error_rows INT, actor_login VARCHAR(200) NOT NULL,
 created_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')), executed_at VARCHAR(30),
 executed_sha VARCHAR(64) GENERATED ALWAYS AS (CASE WHEN status='EXECUTED' THEN file_sha256 ELSE NULL END) STORED,
 UNIQUE KEY ux_import_executed(kind,executed_sha)
);
CREATE TABLE import_row (
 job_id VARCHAR(36) NOT NULL, row_num INT NOT NULL, raw LONGTEXT NOT NULL, error TEXT,
 PRIMARY KEY(job_id,row_num), FOREIGN KEY(job_id) REFERENCES import_job(id) ON DELETE CASCADE
);
