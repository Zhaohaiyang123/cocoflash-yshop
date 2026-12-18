#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
LIB=${JACKSON_LIB:?Set JACKSON_LIB to a directory with Jackson jars}
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/jackyun"
javac -cp "$LIB/*" -d "$TMP" "$SRC"/JackyunParcel*.java "$ROOT/tests/jky_parcels/ParcelFixtureTest.java"
java -cp "$TMP:$LIB/*" ParcelFixtureTest "$ROOT/tests/jky_parcels"
