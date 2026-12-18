-- Add configuration without changing historical orders or quotes.
SET @term_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_checkout_rule' AND column_name='procurement_return_days')=0, 'ALTER TABLE cocoflash_checkout_rule ADD COLUMN procurement_return_days INT NOT NULL DEFAULT 7', 'SELECT 1');
PREPARE term_stmt FROM @term_ddl;
EXECUTE term_stmt;
DEALLOCATE PREPARE term_stmt;
SET @term_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_checkout_rule_audit' AND column_name='procurement_return_days')=0, 'ALTER TABLE cocoflash_checkout_rule_audit ADD COLUMN procurement_return_days INT DEFAULT NULL', 'SELECT 1');
PREPARE term_stmt FROM @term_ddl;
EXECUTE term_stmt;
DEALLOCATE PREPARE term_stmt;
