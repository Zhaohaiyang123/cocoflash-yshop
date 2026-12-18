#!/bin/sh
set -eu
: "${SHOP_MENU_ARTIFACTS:?Set SHOP_MENU_ARTIFACTS to the isolated artifacts directory}"
root=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT HUP INT TERM
cp=$(find "$SHOP_MENU_ARTIFACTS/2996e902000" "$SHOP_MENU_ARTIFACTS/deps" -name '*.jar' -print | tr '\n' ':')
system="$root/yshop-drink-boot3/yshop-module-system/yshop-module-system-biz/src/main/java/co/yixiang/yshop/module/system/controller/admin/auth"
product="$root/yshop-drink-boot3/yshop-module-mall/yshop-module-product-biz/src/main/java/co/yixiang/yshop/module/product/service/cocoflash"
"${JAVA_HOME:?Set JAVA_HOME to Java 17}/bin/javac" -proc:none -cp "$cp" -d "$classes" "$system/CocoMenuProjection.java" "$system/AuthController.java" "$product/CatalogLegacyWebBoundary.java" "$root/tests/shop-menu/CocoMenuProjectionTest.java" "$root/tests/shop-menu/CatalogLegacyBoundaryTest.java"
"$JAVA_HOME/bin/java" -cp "$classes:$cp" co.yixiang.yshop.module.system.controller.admin.auth.CocoMenuProjectionTest
"$JAVA_HOME/bin/java" -cp "$classes:$cp" co.yixiang.yshop.module.product.service.cocoflash.CatalogLegacyBoundaryTest
