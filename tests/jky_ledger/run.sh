#!/bin/sh
set -eu
: "${JACKSON_CP:?Set JACKSON_CP to Jackson jars}"
: "${MYSQL_CP:?Set MYSQL_CP to MySQL connector jar}"
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT HUP INT TERM
javac -cp "$JACKSON_CP:$MYSQL_CP" -d "$build" yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun/*.java yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/JackyunSupplierProjection.java tests/jky_ledger/*.java tests/jky_supplier_port/ProjectionCheck.java
java -cp "$JACKSON_CP:$MYSQL_CP:$build" ProjectionCheck
java -cp "$JACKSON_CP:$MYSQL_CP:$build" co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClientTest
java -cp "$JACKSON_CP:$MYSQL_CP:$build" co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunLedgerTest
