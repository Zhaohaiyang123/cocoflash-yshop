#!/bin/sh
set -eu
: "${JKY_TEST_CLASSPATH:?}" "${JKY_TEST_URL:?}" "${JKY_TEST_USER:?}" "${JKY_TEST_PASSWORD:?}" "${JKY_TEST_DATABASE:?}" "${JKY_MYSQL:?}"
: "${JKY_MIGRATION_024:=yshop-drink-boot3/sql/cocoflash/024_jackyun_sale_times.sql}"
: "${JKY_MIGRATION_026:=yshop-drink-boot3/sql/cocoflash/026_jackyun_wms_receipt.sql}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if [ "${1:-}" = NativeIntakeTest ]; then
  javac -parameters -J-Xmx512m -J-XX:ActiveProcessorCount=2 -J-XX:TieredStopAtLevel=1 -cp "$JKY_TEST_CLASSPATH" -d "$tmp" \
    tests/jky_ledger/JackyunLedgerTest.java tests/jky_ledger/JackyunSaleClientTest.java tests/jky_checkout/*.java \
    tests/jky_sale_flow/FlowAudit.java tests/jky_shipment_feed/NativeIntakeTest.java
  java -Xmx512m -XX:ActiveProcessorCount=2 -cp "$tmp:$JKY_TEST_CLASSPATH" co.yixiang.yshop.module.order.service.cocoflash.jackyun.NativeIntakeTest
  exit 0
fi
for migration in yshop-drink-boot3/sql/cocoflash/008_order_lock.sql yshop-drink-boot3/sql/cocoflash/022_jackyun_sale_ledger.sql yshop-drink-boot3/sql/cocoflash/023_jackyun_shipment_book.sql "$JKY_MIGRATION_024" "$JKY_MIGRATION_026"; do
  MYSQL_PWD="$JKY_TEST_PASSWORD" "$JKY_MYSQL" --no-defaults --no-login-paths --protocol=TCP --host=127.0.0.1 --port=43308 --user="$JKY_TEST_USER" --default-character-set=utf8mb4 "$JKY_TEST_DATABASE" < "$migration" > /dev/null
done
src=yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun
javac -parameters -J-Xmx512m -J-XX:ActiveProcessorCount=2 -J-XX:TieredStopAtLevel=1 -cp "$JKY_TEST_CLASSPATH" -d "$tmp" "$src"/JackyunParcelNormalizer.java "$src"/JackyunParcelReader.java "$src"/JackyunShipmentBook.java "$src"/JackyunShipmentLedgerScope.java "$src"/JackyunShipmentFeed.java tests/jky_shipment_feed/ShipmentFeedTest.java tests/jky_shipment_feed/FeedCorrectionTest.java tests/jky_shipment_feed/PairedSourcesTest.java tests/jky_shipment_feed/SourceLocalTest.java tests/jky_shipment_feed/DispatchIndependentAudit.java tests/jky_shipment_feed/DispatchFinalIndependentAudit.java tests/jky_shipment_feed/MultiOriginalReadbackAudit.java
case "${1:-ShipmentFeedTest}" in ShipmentFeedTest|FeedCorrectionTest|PairedSourcesTest|SourceLocalTest|DispatchIndependentAudit|DispatchFinalIndependentAudit|MultiOriginalReadbackAudit) ;; *) exit 2 ;; esac
java -Xmx512m -XX:ActiveProcessorCount=2 -cp "$tmp:$JKY_TEST_CLASSPATH" "${1:-ShipmentFeedTest}"
