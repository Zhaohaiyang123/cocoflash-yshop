-- Member-owned purchase intents and immutable purchase snapshots.
CREATE TABLE IF NOT EXISTS cocoflash_order_intent (
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  submission_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  quote_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  outcome VARCHAR(24) NOT NULL,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (tenant_id, member_id, submission_key),
  KEY ix_order_intent_order (order_no)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_purchase_order (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  quote_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  snapshot_json JSON NOT NULL,
  state VARCHAR(40) NOT NULL,
  reason VARCHAR(255) NOT NULL DEFAULT '',
  review_previous_state VARCHAR(40) DEFAULT NULL,
  shortages_json JSON NOT NULL,
  cancel_requested BOOLEAN NOT NULL DEFAULT FALSE,
  send_started BOOLEAN NOT NULL DEFAULT FALSE,
  payment_deadline DATETIME(3) DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  KEY ix_purchase_order_member (tenant_id,member_id,created_at,order_no),
  KEY ix_purchase_order_quote (tenant_id,member_id,quote_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_purchase_order_line (
  line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  sku_id BIGINT NOT NULL,
  line_json JSON NOT NULL,
  UNIQUE KEY uq_purchase_order_sku (order_no,sku_id),
  CONSTRAINT fk_purchase_line_order FOREIGN KEY (order_no) REFERENCES cocoflash_purchase_order(order_no)
) ENGINE=InnoDB;

-- Consumption is retained separately so historic duplicate originals remain visible.
CREATE TABLE IF NOT EXISTS cocoflash_quote_order_binding (
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  quote_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  state VARCHAR(20) NOT NULL,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  PRIMARY KEY (tenant_id,member_id,quote_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_mock_sale_barrier (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  blocked BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB;

-- These rows exist only for the explicitly activated local vendor simulator.
CREATE TABLE IF NOT EXISTS cocoflash_mock_inventory (
  erp_instance VARBINARY(128) NOT NULL,
  erp_sku_id VARBINARY(255) NOT NULL,
  available_boxes BIGINT UNSIGNED NOT NULL,
  PRIMARY KEY (erp_instance,erp_sku_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_mock_sale (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  state VARCHAR(20) NOT NULL,
  buyer_role VARCHAR(20) DEFAULT NULL,
  buyer_subject VARCHAR(64) DEFAULT NULL,
  amount_fen BIGINT UNSIGNED DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  locked_at DATETIME(3) DEFAULT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS cocoflash_mock_sale_line (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  sku_id BIGINT NOT NULL,
  order_line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  erp_instance VARBINARY(128) NOT NULL,
  erp_sku_id VARBINARY(255) NOT NULL,
  requested_boxes INT UNSIGNED NOT NULL,
  unit_fen INT UNSIGNED DEFAULT NULL,
  locked_boxes INT UNSIGNED NOT NULL,
  released_boxes INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (order_no,sku_id),
  CONSTRAINT fk_mock_sale_line_sale FOREIGN KEY (order_no) REFERENCES cocoflash_mock_sale(order_no)
) ENGINE=InnoDB;

-- Upgrade the early local mock without inventing supplier facts. The deterministic
-- line ID is a new internal mapping of the already frozen order number and SKU.
DROP PROCEDURE IF EXISTS cocoflash_upgrade_order_008;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_order_008()
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_order_intent' AND index_name='uq_order_intent_order' AND non_unique=0) THEN
    ALTER TABLE cocoflash_order_intent DROP INDEX uq_order_intent_order;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_order_intent' AND index_name='ix_order_intent_order') THEN
    ALTER TABLE cocoflash_order_intent ADD KEY ix_order_intent_order (order_no);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_purchase_order' AND index_name='ix_purchase_order_quote') THEN
    ALTER TABLE cocoflash_purchase_order ADD KEY ix_purchase_order_quote (tenant_id,member_id,quote_id);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_purchase_order' AND column_name='review_previous_state') THEN
    ALTER TABLE cocoflash_purchase_order ADD COLUMN review_previous_state VARCHAR(40) DEFAULT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_sale' AND column_name='buyer_role') THEN
    ALTER TABLE cocoflash_mock_sale ADD COLUMN buyer_role VARCHAR(20) DEFAULT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_sale' AND column_name='buyer_subject') THEN
    ALTER TABLE cocoflash_mock_sale ADD COLUMN buyer_subject VARCHAR(64) DEFAULT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_sale' AND column_name='amount_fen') THEN
    ALTER TABLE cocoflash_mock_sale ADD COLUMN amount_fen BIGINT UNSIGNED DEFAULT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_sale_line' AND column_name='order_line_id') THEN
    ALTER TABLE cocoflash_mock_sale_line ADD COLUMN order_line_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_sale_line' AND column_name='unit_fen') THEN
    ALTER TABLE cocoflash_mock_sale_line ADD COLUMN unit_fen INT UNSIGNED DEFAULT NULL;
  END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_order_008();
DROP PROCEDURE cocoflash_upgrade_order_008;

INSERT IGNORE INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no)
SELECT tenant_id,member_id,quote_id,CASE WHEN COUNT(*)=1 THEN 'SINGLE' ELSE 'AMBIGUOUS' END,
       CASE WHEN COUNT(*)=1 THEN MIN(order_no) ELSE NULL END
FROM cocoflash_purchase_order GROUP BY tenant_id,member_id,quote_id;

INSERT IGNORE INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no)
SELECT tenant_id,member_id,quote_id,'STALE',NULL FROM cocoflash_order_intent
WHERE outcome='STALE' GROUP BY tenant_id,member_id,quote_id;

INSERT IGNORE INTO cocoflash_purchase_order_line(line_id,order_no,sku_id,line_json)
SELECT MD5(CONCAT(o.order_no,':',j.sku_id)),o.order_no,j.sku_id,
       JSON_EXTRACT(o.snapshot_json,CONCAT('$.lines[',j.ord-1,']'))
FROM cocoflash_purchase_order o
JOIN JSON_TABLE(o.snapshot_json,'$.lines[*]' COLUMNS (ord FOR ORDINALITY, sku_id BIGINT PATH '$.skuId' NULL ON ERROR)) j
WHERE j.sku_id > 0
  AND (SELECT COUNT(*) FROM JSON_TABLE(o.snapshot_json,'$.lines[*]' COLUMNS (sku_id BIGINT PATH '$.skuId' NULL ON ERROR)) d WHERE d.sku_id=j.sku_id)=1;

UPDATE cocoflash_mock_sale s JOIN cocoflash_purchase_order o ON o.order_no=s.order_no
SET s.buyer_role=COALESCE(s.buyer_role,CASE WHEN JSON_TYPE(JSON_EXTRACT(o.snapshot_json,'$.role'))='STRING'
        AND JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.role')) IN ('RETAIL','STORE','WHOLESALE')
        THEN JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.role')) ELSE NULL END),
    s.buyer_subject=COALESCE(s.buyer_subject,NULLIF(JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.subjectId')),'null')),
    s.amount_fen=COALESCE(s.amount_fen,CASE WHEN JSON_TYPE(JSON_EXTRACT(o.snapshot_json,'$.totalFen'))='INTEGER'
        AND CAST(JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.totalFen')) AS SIGNED) BETWEEN 0 AND 9007199254740991
        THEN CAST(JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.totalFen')) AS UNSIGNED) ELSE NULL END)
WHERE s.buyer_role IS NULL OR s.amount_fen IS NULL;

UPDATE cocoflash_mock_sale_line s JOIN cocoflash_purchase_order_line o ON o.order_no=s.order_no AND o.sku_id=s.sku_id
SET s.order_line_id=COALESCE(s.order_line_id,o.line_id),
    s.unit_fen=COALESCE(s.unit_fen,CAST(JSON_UNQUOTE(JSON_EXTRACT(o.line_json,'$.unitFen')) AS UNSIGNED))
WHERE (s.order_line_id IS NULL OR s.unit_fen IS NULL)
  AND JSON_TYPE(JSON_EXTRACT(o.line_json,'$.unitFen'))='INTEGER'
  AND CAST(JSON_UNQUOTE(JSON_EXTRACT(o.line_json,'$.unitFen')) AS SIGNED) BETWEEN 1 AND 2147483647
  AND CAST(JSON_UNQUOTE(JSON_EXTRACT(o.line_json,'$.boxes')) AS UNSIGNED)=s.requested_boxes
  AND JSON_UNQUOTE(JSON_EXTRACT(o.line_json,'$.erpInstance'))=CONVERT(s.erp_instance USING utf8mb4)
  AND JSON_UNQUOTE(JSON_EXTRACT(o.line_json,'$.erpSkuId'))=CONVERT(s.erp_sku_id USING utf8mb4);

UPDATE cocoflash_purchase_order o JOIN cocoflash_mock_sale s ON s.order_no=o.order_no
SET o.review_previous_state=o.state,o.state='HISTORIC_REVIEW',o.reason='历史模拟锁货资料不完整，请按原单核实',o.updated_at=NOW(3)
WHERE o.state <> 'HISTORIC_REVIEW'
  AND (s.buyer_role IS NULL OR s.amount_fen IS NULL
       OR COALESCE(JSON_TYPE(JSON_EXTRACT(o.snapshot_json,'$.role')),'') <> 'STRING'
       OR COALESCE(JSON_TYPE(JSON_EXTRACT(o.snapshot_json,'$.totalFen')),'') <> 'INTEGER'
       OR s.buyer_role NOT IN ('RETAIL','STORE','WHOLESALE')
       OR (s.buyer_role IN ('STORE','WHOLESALE') AND (s.buyer_subject IS NULL OR s.buyer_subject=''))
       OR s.state NOT IN ('LOCKED','PARTIAL','UNKNOWN','RELEASED')
       OR (o.state IN ('WAIT_PAY','CANCEL_PENDING_PAYMENT_CHECK') AND s.state <> 'LOCKED')
       OR EXISTS (SELECT 1 FROM cocoflash_mock_sale_line x WHERE x.order_no=o.order_no AND
             (x.locked_boxes > x.requested_boxes OR x.released_boxes > x.locked_boxes
              OR (s.state='LOCKED' AND (x.locked_boxes<>x.requested_boxes OR x.released_boxes<>0))
              OR (s.state='RELEASED' AND x.released_boxes<>x.locked_boxes)))
       OR s.buyer_role <> JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.role'))
       OR NOT (s.buyer_subject <=> NULLIF(JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.subjectId')),'null'))
       OR s.amount_fen <> CAST(JSON_UNQUOTE(JSON_EXTRACT(o.snapshot_json,'$.totalFen')) AS UNSIGNED)
       OR (SELECT COUNT(*) FROM cocoflash_purchase_order_line l WHERE l.order_no=o.order_no) <> COALESCE(JSON_LENGTH(JSON_EXTRACT(o.snapshot_json,'$.lines')),-1)
       OR (SELECT COUNT(*) FROM cocoflash_mock_sale_line l WHERE l.order_no=o.order_no) <> (SELECT COUNT(*) FROM cocoflash_purchase_order_line l WHERE l.order_no=o.order_no)
       OR EXISTS (SELECT 1 FROM cocoflash_mock_sale_line l LEFT JOIN cocoflash_purchase_order_line p ON p.order_no=l.order_no AND p.sku_id=l.sku_id
           WHERE l.order_no=o.order_no AND (l.order_line_id IS NULL OR l.unit_fen IS NULL OR p.line_id IS NULL OR l.order_line_id<>p.line_id
              OR l.unit_fen<>CAST(JSON_UNQUOTE(JSON_EXTRACT(p.line_json,'$.unitFen')) AS UNSIGNED)
              OR l.requested_boxes<>CAST(JSON_UNQUOTE(JSON_EXTRACT(p.line_json,'$.boxes')) AS UNSIGNED)
              OR CONVERT(l.erp_instance USING utf8mb4)<>JSON_UNQUOTE(JSON_EXTRACT(p.line_json,'$.erpInstance'))
              OR CONVERT(l.erp_sku_id USING utf8mb4)<>JSON_UNQUOTE(JSON_EXTRACT(p.line_json,'$.erpSkuId')))));
