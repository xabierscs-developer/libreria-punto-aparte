-- Permitir saldo negativo tanto en el saldo acumulado como en el histórico.
SET @drop_customer_balance_check = (
  SELECT IFNULL(CONCAT('ALTER TABLE customer_balance DROP CHECK `', tc.CONSTRAINT_NAME, '`'), 'SELECT 1')
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
     AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
   WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
     AND tc.TABLE_NAME = 'customer_balance'
     AND tc.CONSTRAINT_TYPE = 'CHECK'
     AND cc.CHECK_CLAUSE LIKE '%balance_cents%>=%'
   LIMIT 1
);
PREPARE stmt FROM @drop_customer_balance_check;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @drop_ledger_balance_check = (
  SELECT IFNULL(CONCAT('ALTER TABLE ledger_entry DROP CHECK `', tc.CONSTRAINT_NAME, '`'), 'SELECT 1')
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
     AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
   WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
     AND tc.TABLE_NAME = 'ledger_entry'
     AND tc.CONSTRAINT_TYPE = 'CHECK'
     AND cc.CHECK_CLAUSE LIKE '%balance_after_cents%>=%'
   LIMIT 1
);
PREPARE stmt FROM @drop_ledger_balance_check;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
