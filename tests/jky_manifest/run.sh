#!/bin/sh
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
target="$root/yshop-drink-boot3/yshop-module-mall/yshop-module-product-biz/src/test/java/co/yixiang/yshop/module/product/service/cocoflash/JackyunStoreCatalogTest.java"
if [ -e "$target" ]; then
    printf '%s\n' 'Temporary test destination already exists; refusing to overwrite.' >&2
    exit 1
fi
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
: "${CATALOG_MAVEN:?Set CATALOG_MAVEN to the Maven executable}"
trap 'rm -f "$target"' EXIT HUP INT TERM
cp "$root/tests/jky_manifest/JackyunStoreCatalogTest.java" "$target"
"$CATALOG_MAVEN" -f "$root/yshop-drink-boot3/pom.xml" -pl yshop-module-mall/yshop-module-product-biz -am \
  -Dtest=JackyunStoreCatalogTest -Dsurefire.failIfNoSpecifiedTests=false test -q
