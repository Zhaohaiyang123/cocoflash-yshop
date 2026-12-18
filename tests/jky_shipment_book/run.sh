#!/bin/sh
set -eu
: "${JACKSON_LIB:?}" "${MYSQL_JAR:?}" "${JKY_TEST_URL:?}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun
javac -cp "$JACKSON_LIB/*:$MYSQL_JAR" -d "$tmp" "$src"/JackyunParcel*.java "$src"/JackyunShipmentBook.java "$src"/JackyunShipmentLedgerScope.java "$src"/JackyunSaleClient.java tests/jky_shipment_book/ShipmentBookTest.java tests/jky_parcels/ParcelFixtureTest.java
java -cp "$tmp:$JACKSON_LIB/*:$MYSQL_JAR" ShipmentBookTest
