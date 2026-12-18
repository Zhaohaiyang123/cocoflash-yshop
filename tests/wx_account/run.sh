#!/bin/sh
# SP names the lead-provided isolated test tools and locally cached dependencies.
set -eu
: "${SP:?Set SP to the isolated test tools directory}"
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT HUP INT TERM
cp="$SP/artifacts/8b560138000/*:$SP/artifacts/deps/*"
base=yshop-drink-boot3/yshop-module-member/yshop-module-member-biz/src/main/java/co/yixiang/yshop/module/member
web=yshop-drink-boot3/yshop-framework/yshop-spring-boot-starter-web/src/main/java/co/yixiang/yshop/framework
javac -J-Xmx512m -cp "$cp" -d "$classes" \
  "$base/service/cocoflash/WechatSdkLogGuard.java" "$base/service/cocoflash/WechatAccountService.java" "$base/service/auth/MemberAuthServiceImpl.java" \
  "$base/service/user/MemberUserServiceImpl.java" "$base/controller/app/social/AppSocialUserController.java" \
  "$base/controller/app/auth/AppAuthController.java" "$web/apilog/core/interceptor/ApiAccessLogInterceptor.java" \
  "$web/web/core/handler/GlobalExceptionHandler.java" tests/wx_account/WechatAccountTest.java tests/wx_account/WechatProviderTest.java tests/wx_account/IndependentAccount.java tests/wx_account/IndependentWeb.java
java -Xmx512m -cp "$classes:$cp" WechatProviderTest
java -Xmx512m -cp "$classes:$cp" IndependentWeb
python3 "$SP/db_test.py" java -Xmx512m -cp "$classes:$cp" WechatAccountTest
python3 "$SP/db_test.py" java -Xmx512m -cp "$classes:$cp" IndependentAccount
