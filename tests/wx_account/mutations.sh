#!/bin/sh
# Mutants are built only in a throwaway directory and must be rejected.
set -eu
: "${SP:?Set SP to the isolated test tools directory}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT HUP INT TERM
cp="$SP/artifacts/8b560138000/*:$SP/artifacts/deps/*"
base=yshop-drink-boot3/yshop-module-member/yshop-module-member-biz/src/main/java/co/yixiang/yshop/module/member
mkdir -p "$tmp/fixed" "$tmp/mutant" "$tmp/source"
javac -J-Xmx512m -cp "$cp" -d "$tmp/fixed" \
  "$base/service/cocoflash/WechatSdkLogGuard.java" "$base/service/cocoflash/WechatAccountService.java" \
  "$base/service/auth/MemberAuthServiceImpl.java" "$base/service/user/MemberUserServiceImpl.java" \
  "$base/controller/app/social/AppSocialUserController.java" "$base/controller/app/auth/AppAuthController.java" \
  tests/wx_account/IndependentAccount.java tests/wx_account/IndependentWeb.java
python3 - "$base" "$tmp/source" <<'PY'
from pathlib import Path
import sys
base, target = map(Path, sys.argv[1:])
account=(base/'service/cocoflash/WechatAccountService.java').read_text()
assert '!Boolean.FALSE.equals(user.getDeleted())' in account and 'BINARY routine_openid=BINARY ?' in account
account=account.replace('!Boolean.FALSE.equals(user.getDeleted())', 'Boolean.TRUE.equals(user.getDeleted())').replace('BINARY routine_openid=BINARY ?', 'routine_openid=?')
(target/'WechatAccountService.java').write_text(account)
auth=(base/'service/auth/MemberAuthServiceImpl.java').read_text()
assert '!appId.equals(phone.getWatermark().getAppid())' in auth
(target/'MemberAuthServiceImpl.java').write_text(auth.replace('!appId.equals(phone.getWatermark().getAppid())', 'false'))
guard=(base/'service/cocoflash/WechatSdkLogGuard.java').read_text()
assert 'DEPTH.get() != null && DEPTH.get() > 0' in guard
(target/'WechatSdkLogGuard.java').write_text(guard.replace('DEPTH.get() != null && DEPTH.get() > 0', 'false'))
controller=(base/'controller/app/auth/AppAuthController.java').read_text()
assert 'return CommonResult.error(403, "微信登录暂时无法完成，请重试或联系工作人员核实");' in controller
(target/'AppAuthController.java').write_text(controller.replace('return CommonResult.error(403, "微信登录暂时无法完成，请重试或联系工作人员核实");', 'return CommonResult.error(403, denied.getMessage());'))
PY
javac -J-Xmx512m -cp "$tmp/fixed:$cp" -d "$tmp/mutant" "$tmp/source/WechatAccountService.java" "$tmp/source/WechatSdkLogGuard.java" "$tmp/source/MemberAuthServiceImpl.java" "$tmp/source/AppAuthController.java"
if python3 "$SP/db_test.py" java -Xmx512m -cp "$tmp/mutant:$tmp/fixed:$cp" IndependentAccount > "$tmp/account.log" 2>&1; then
  echo 'ERROR account mutants escaped' >&2; exit 1
fi
rg -q 'FAIL null deletion flag' "$tmp/account.log"
rg -q 'FAIL case-distinct identity can bind' "$tmp/account.log"
if java -Xmx512m -cp "$tmp/mutant:$tmp/fixed:$cp" IndependentWeb > "$tmp/web.log" 2>&1; then
  echo 'ERROR SDK mutants escaped' >&2; exit 1
fi
rg -q 'FAIL SDK WARN omits login placeholder' "$tmp/web.log"
rg -q 'FAIL wrong-app watermark is denied' "$tmp/web.log"
rg -q 'FAIL HTTP-facing denial preserves staff-action guidance' "$tmp/web.log"
echo 'Observed: null deletion, identity collation, SDK logging, watermark and unsafe error mutants detected'
