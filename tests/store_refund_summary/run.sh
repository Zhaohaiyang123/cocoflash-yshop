#!/bin/sh
set -eu
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT HUP INT TERM
javac -d "$build" yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/OrdinaryRefundSummary.java tests/store_refund_summary/RefundSummaryCheck.java
java -cp "$build" co.yixiang.yshop.module.order.service.cocoflash.RefundSummaryCheck
