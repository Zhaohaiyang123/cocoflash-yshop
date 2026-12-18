#!/usr/bin/env python3
"""Disposable MySQL 8 integration check. Requires a private socket and mysql client."""
import argparse
import os
import pty
import select
import time
import concurrent.futures
import sys
import tempfile
import secrets
import pathlib
import subprocess
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[2]
DUMP = ROOT / 'yshop-drink-boot3/sql/yixiang-drink-open.sql'
RUNNER = ROOT / 'yshop-drink-boot3/sql/cocoflash/apply_identity.py'
p = argparse.ArgumentParser()
p.add_argument('--mysql', required=True)
p.add_argument('--socket', required=True)
p.add_argument('--tcp-port', type=int)
a = p.parse_args()
cmd = [a.mysql, '--no-defaults', '--protocol=socket', '--socket=' + a.socket,
       '--user=root', '--batch', '--skip-column-names', '--default-character-set=utf8mb4']

def run(sql, db=None, expect=True):
    proc = subprocess.run(cmd + ([db] if db else []), input=sql, text=True,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if (proc.returncode == 0) != expect:
        raise AssertionError(f'Unexpected SQL result: {sql[:180]}\n{proc.stderr}')
    return proc.stdout.strip() if expect else proc.stderr.strip()

def snapshot(db):
    return run("SELECT id,username FROM system_users ORDER BY id; SELECT id,store_name FROM yshop_store_product ORDER BY id; SELECT id,product_id,sku,stock,price FROM yshop_store_product_attr_value ORDER BY id", db)

def check(condition, message):
    if not condition:
        raise AssertionError(message)

def apply(db, expect=True, cause=None, defaults=None, env=None, tcp=False):
    transport = ['--host', '127.0.0.1', '--port', str(a.tcp_port)] if tcp else ['--socket', a.socket]
    proc = subprocess.run([sys.executable, str(RUNNER), '--mysql', a.mysql, '--defaults-file', defaults or root_config, *transport, '--database', db], text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env)
    check((proc.returncode == 0) == expect, f'migration unexpected result: {proc.stderr}')
    if cause:
        check(cause in proc.stderr, f'migration missing diagnostic {cause}: {proc.stderr}')
    return proc.stdout if expect else proc.stderr

def reject(db, sql, label, cause):
    err = run(sql, db, False)
    check(cause in err, f'{label}: expected {cause}, got {err}')
    print('rejected', label, err.splitlines()[-1])

version = run('SELECT VERSION()')
check(version.startswith('8.'), f'Expected MySQL 8.x, got {version}')
print('server:', version)
dbs = ['cf_test_' + uuid.uuid4().hex[:12] for _ in range(2)]
created = []
user_created = False
account = 'cf_' + uuid.uuid4().hex[:12]
password = secrets.token_hex(24)
private_dir = tempfile.TemporaryDirectory(prefix='cf-mysql-')
root_config = str(pathlib.Path(private_dir.name) / 'root.cnf')
user_config = str(pathlib.Path(private_dir.name) / 'user.cnf')
pathlib.Path(root_config).write_text('[client]\nuser=root\n')
pathlib.Path(user_config).write_text('[client]\nuser=' + account + '\npassword=' + password + '\ninit-command=SET SESSION sql_quote_show_create=0\n')
pathlib.Path(root_config).chmod(0o600)
pathlib.Path(user_config).chmod(0o600)
try:
    for db in dbs:
        run(f'CREATE DATABASE `{db}` CHARACTER SET utf8mb4')
        created.append(db)
        run(DUMP.read_text(), db)
    fresh, upgrade = dbs
    run(f"CREATE USER '{account}'@'localhost' IDENTIFIED BY '{password}'")
    user_created = True
    run(f"GRANT CREATE ON `{upgrade}`.* TO '{account}'@'localhost'")
    run(f"GRANT REFERENCES ON `{upgrade}`.yshop_store_product_attr_value TO '{account}'@'localhost'")
    user_cmd = [a.mysql, '--defaults-file=' + user_config, '--protocol=socket', '--socket=' + a.socket, '--batch', '--skip-column-names', upgrade]
    quoting = subprocess.run(user_cmd, input='SELECT CURRENT_USER(), @@session.sql_quote_show_create', text=True, capture_output=True, check=True).stdout.strip()
    check(quoting == account + '@localhost\t0', 'non-root account or alternate quoting not active')
    print('non-root authenticated; initial sql_quote_show_create=0')
    wrong_config = str(pathlib.Path(private_dir.name) / 'wrong.cnf')
    pathlib.Path(wrong_config).write_text('[client]\nuser=' + account + '\npassword=' + secrets.token_hex(24) + '\n')
    pathlib.Path(wrong_config).chmod(0o600)
    apply(upgrade, False, 'ERROR 1045', defaults=wrong_config)
    print('incorrect credentials rejected: ERROR 1045')
    ambient_env = dict(os.environ, MYSQL_TEST_LOGIN_FILE=str(pathlib.Path(private_dir.name) / 'ambient.login'))
    master, slave = pty.openpty()
    editor = subprocess.Popen([str(pathlib.Path(a.mysql).with_name('mysql_config_editor')), 'set', '--login-path=client', '--user=' + account, '--password', '--skip-warn'], stdin=slave, stdout=slave, stderr=slave, env=ambient_env)
    os.close(slave)
    try:
        prompt = b''
        deadline = time.monotonic() + 10
        while b'password' not in prompt.lower() and time.monotonic() < deadline:
            if select.select([master], [], [], 0.2)[0]:
                prompt += os.read(master, 4096)
        check(b'password' in prompt.lower(), 'login editor prompt missing')
        os.write(master, (password + '\n').encode())
        check(editor.wait(timeout=10) == 0, 'login editor failed')
    finally:
        if editor.poll() is None:
            editor.kill()
            editor.wait()
        os.close(master)
    ambient = subprocess.run([a.mysql, '--no-defaults', '--protocol=socket', '--socket=' + a.socket, '--batch', '--skip-column-names', upgrade], input='SELECT CURRENT_USER()', text=True, capture_output=True, env=ambient_env)
    check(ambient.returncode == 0 and ambient.stdout.strip() == account + '@localhost', 'ambient login control failed')
    before = snapshot(upgrade)
    apply(upgrade, False, 'ERROR 1045', defaults=wrong_config, env=ambient_env)
    no_password = str(pathlib.Path(private_dir.name) / 'no-password.cnf')
    pathlib.Path(no_password).write_text('[client]\nuser=' + account + '\n')
    pathlib.Path(no_password).chmod(0o600)
    password_env = dict(ambient_env, MYSQL_PWD=password)
    apply(upgrade, False, 'ERROR 1045', defaults=no_password, env=password_env)
    apply(upgrade, False, 'ERROR 1045', defaults=wrong_config, env=password_env)
    if a.tcp_port:
        apply(upgrade, False, 'ERROR 1045', defaults=no_password, env=password_env, tcp=True)
        apply(upgrade, False, 'ERROR 1045', defaults=wrong_config, env=password_env, tcp=True)
    apply(upgrade, False, 'Failed to open required defaults file', defaults=str(pathlib.Path(private_dir.name) / 'missing.cnf'), env=ambient_env)
    check(snapshot(upgrade) == before, 'failed credentials changed legacy data')
    check(run("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='cocoflash_erp_sku_identity'", upgrade) == '0', 'failed credentials created mapping table')
    print('valid ambient login ignored for wrong and missing explicit credentials')
    # A known synthetic modification represents data accumulated by a running store.
    run("UPDATE yshop_store_product_attr_value SET stock=123,price=12.34 WHERE id=140", upgrade)
    check(run("SELECT CONCAT(stock, ':', price) FROM yshop_store_product_attr_value WHERE id=140", upgrade) == '123:12.34', 'synthetic baseline missing')
    baseline = snapshot(upgrade)
    fresh_baseline = snapshot(fresh)
    print('sample baseline:', baseline.splitlines()[0])
    print('baseline rows (staff, products, SKUs):', run('SELECT (SELECT COUNT(*) FROM system_users), (SELECT COUNT(*) FROM yshop_store_product), (SELECT COUNT(*) FROM yshop_store_product_attr_value)', upgrade))
    # Create with unquoted CHECK expressions to test an existing legal table.
    ddl = (ROOT / 'yshop-drink-boot3/sql/cocoflash/001_erp_sku_identity.sql').read_text()
    run('SET SESSION sql_quote_show_create=0;\n' + ddl, fresh)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(apply, [fresh] * 4))
    check(snapshot(fresh) == fresh_baseline, 'fresh import rows changed')
    apply(upgrade, defaults=user_config, env=password_env)
    if a.tcp_port:
        apply(upgrade, defaults=user_config, env=password_env, tcp=True)
        print('correct credentials succeeded on socket and TCP')
    check(snapshot(upgrade) == baseline, 'existing staff/product/SKU rows changed')
    check(run('SELECT COUNT(*) FROM cocoflash_erp_sku_identity', upgrade) == '0', 'mapping must start empty')
    ids = run('SELECT id FROM yshop_store_product_attr_value ORDER BY id LIMIT 3', upgrade).splitlines()
    check(len(ids) == 3, 'expected three SKU rows')
    x, y, z = ids
    run(f"INSERT INTO cocoflash_erp_sku_identity VALUES ({x},'test-company-1','Sku-A'),({y},'test-company-2','Sku-A'),({z},'test-company-1','sku-a')", upgrade)
    reject(upgrade, f"INSERT INTO cocoflash_erp_sku_identity VALUES ({y},'test-company-1','other')", 'one mapping per SKU', 'ERROR 1062')
    reject(upgrade, f"UPDATE cocoflash_erp_sku_identity SET erp_instance='test-company-1', erp_sku_id='Sku-A' WHERE sku_id={y}", 'duplicate scoped ERP identity', 'ERROR 1062')
    reject(upgrade, f"UPDATE cocoflash_erp_sku_identity SET erp_sku_id=' ' WHERE sku_id={y}", 'empty identity', 'ERROR 3819')
    reject(upgrade, "INSERT INTO cocoflash_erp_sku_identity VALUES (999999999,'test','x')", 'missing SKU', 'ERROR 1452')
    mapping = run('SELECT sku_id,HEX(erp_instance),HEX(erp_sku_id) FROM cocoflash_erp_sku_identity ORDER BY sku_id', upgrade)
    apply(upgrade)
    check(mapping == run('SELECT sku_id,HEX(erp_instance),HEX(erp_sku_id) FROM cocoflash_erp_sku_identity ORDER BY sku_id', upgrade), 'mappings changed on replay')
    check(snapshot(upgrade) == baseline, 'existing staff/product/SKU rows changed')
    reject(upgrade, f"SET SESSION sql_mode='STRICT_ALL_TABLES'; UPDATE cocoflash_erp_sku_identity SET erp_sku_id=REPEAT('a',256) WHERE sku_id={x}", 'strict overlength', 'ERROR 1406')
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(apply, [upgrade] * 4))
    run('ALTER TABLE cocoflash_erp_sku_identity DROP INDEX uk_erp_instance_sku', upgrade)
    drift = apply(upgrade, False, 'uk_erp_instance_sku', defaults=user_config)
    print('planted schema drift caught:', drift.splitlines()[0])
    check(mapping == run('SELECT sku_id,HEX(erp_instance),HEX(erp_sku_id) FROM cocoflash_erp_sku_identity ORDER BY sku_id', upgrade), 'drift handling changed mappings')
    run('ALTER TABLE cocoflash_erp_sku_identity ADD UNIQUE KEY uk_erp_instance_sku (erp_instance,erp_sku_id)', upgrade)
    run('ALTER TABLE cocoflash_erp_sku_identity DROP CHECK chk_erp_instance_nonempty, ADD CONSTRAINT `chk_erp_instance_nonempty``` CHECK (OCTET_LENGTH(TRIM(erp_instance)) > 0)', upgrade)
    damaged_schema = run('SHOW CREATE TABLE cocoflash_erp_sku_identity', upgrade)
    drift = apply(upgrade, False, 'chk_erp_instance_nonempty', defaults=user_config)
    check(run('SHOW CREATE TABLE cocoflash_erp_sku_identity', upgrade) == damaged_schema, 'constraint-name check changed schema')
    check(mapping == run('SELECT sku_id,HEX(erp_instance),HEX(erp_sku_id) FROM cocoflash_erp_sku_identity ORDER BY sku_id', upgrade), 'constraint-name check changed mappings')
    print('planted backtick in constraint name rejected')
    run('ALTER TABLE cocoflash_erp_sku_identity DROP CHECK `chk_erp_instance_nonempty```, ADD CONSTRAINT chk_erp_instance_nonempty CHECK (OCTET_LENGTH(TRIM(erp_instance)) > 0)', upgrade)
    apply(upgrade)
    # Deliberate transient damage proves the preservation check detects changed business data.
    run(f'UPDATE yshop_store_product_attr_value SET stock=stock+1 WHERE id={x}', upgrade)
    try:
        check(snapshot(upgrade) == baseline, 'existing staff/product/SKU rows changed')
    except AssertionError as e:
        print('planted defect caught:', e)
    else:
        raise AssertionError('planted defect was not caught')
    run(f'UPDATE yshop_store_product_attr_value SET stock=stock-1 WHERE id={x}', upgrade)
    check(snapshot(upgrade) == baseline, 'existing staff/product/SKU rows changed')
    print('PASS: fresh install, populated upgrade, constraints, repeat and sentinel')
finally:
    if user_created:
        run(f"DROP USER '{account}'@'localhost'")
    private_dir.cleanup()
    for db in created:
        run(f'DROP DATABASE IF EXISTS `{db}`')
