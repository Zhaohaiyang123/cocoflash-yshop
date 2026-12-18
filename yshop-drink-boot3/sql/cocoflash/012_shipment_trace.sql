-- Search aid for previously proven parcels; warehouse source remains independent.
CREATE TABLE IF NOT EXISTS cocoflash_shipment_proven_lot (
 lot VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 order_no VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY (lot,order_no), KEY ix_proven_lot_order (order_no)
) ENGINE=InnoDB;
INSERT IGNORE INTO cocoflash_shipment_proven_lot(lot,order_no)
SELECT DISTINCT j.lot, p.order_no FROM cocoflash_shipment_proven p,
 JSON_TABLE(p.snapshot_json, '$.packages[*].lines[*]' COLUMNS (lot VARCHAR(128) PATH '$.lot')) j
WHERE j.lot IS NOT NULL AND j.lot <> '';
DROP PROCEDURE IF EXISTS cocoflash_upgrade_shipment_trace_012;
DELIMITER //
CREATE PROCEDURE cocoflash_upgrade_shipment_trace_012()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_parcel_line' AND index_name='ix_mock_parcel_line_lot') THEN
  ALTER TABLE cocoflash_mock_parcel_line ADD KEY ix_mock_parcel_line_lot (lot,parcel_id);
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_shipment_job' AND index_name='ix_mock_job_complete') THEN
  ALTER TABLE cocoflash_mock_shipment_job ADD KEY ix_mock_job_complete (read_complete,order_no);
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='cocoflash_mock_parcel' AND index_name='ix_mock_parcel_dispatch') THEN
  ALTER TABLE cocoflash_mock_parcel ADD KEY ix_mock_parcel_dispatch (dispatched_at,order_no,parcel_id),
   ADD KEY ix_mock_parcel_pickup (picked_up_at,order_no), ADD KEY ix_mock_parcel_signature (signed_at,order_no);
 END IF;
END//
DELIMITER ;
CALL cocoflash_upgrade_shipment_trace_012();
DROP PROCEDURE cocoflash_upgrade_shipment_trace_012;
