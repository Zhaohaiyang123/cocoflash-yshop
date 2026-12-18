-- The following local ledgers are only accessed in the explicit synthetic mock profile.
CREATE TABLE IF NOT EXISTS cocoflash_mock_wechat_trade (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  request_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  merchant_id VARCHAR(64) NOT NULL,
  app_id VARCHAR(64) NOT NULL,
  currency CHAR(3) NOT NULL,
  amount_fen BIGINT UNSIGNED NOT NULL,
  state VARCHAR(20) NOT NULL,
  transaction_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  paid_at DATETIME(3) DEFAULT NULL,
  created_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_mock_wechat_request (request_id),
  UNIQUE KEY uq_mock_wechat_transaction (transaction_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_payment_receipt (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  transaction_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  amount_fen BIGINT UNSIGNED NOT NULL,
  paid_at DATETIME(3) NOT NULL,
  observed_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_payment_transaction (transaction_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_refund (
  refund_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  purpose VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  transaction_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  amount_fen BIGINT UNSIGNED NOT NULL,
  state VARCHAR(20) NOT NULL,
  completed_at DATETIME(3) DEFAULT NULL,
  UNIQUE KEY uq_mock_refund_purpose (order_no,purpose),
  KEY ix_mock_refund_order (order_no)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_mock_handoff (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  state VARCHAR(20) NOT NULL,
  handoff_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  accepted_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_mock_handoff_no (handoff_no)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_payment_review (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  tenant_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  decision VARCHAR(24) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  KEY ix_payment_review_order (order_no,id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS cocoflash_cart_restore (
  order_no CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  restore_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME(3) NOT NULL
) ENGINE=InnoDB;
