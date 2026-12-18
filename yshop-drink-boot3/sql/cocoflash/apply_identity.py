#!/usr/bin/env python3
"""Apply the identity increment and reject any existing incompatible table."""
import argparse
import difflib
import pathlib
import os
import subprocess
import sys

p = argparse.ArgumentParser()
p.add_argument('--mysql', required=True)
p.add_argument('--defaults-file', required=True, help='Private MySQL client option file')
transport = p.add_mutually_exclusive_group(required=True)
transport.add_argument('--socket')
transport.add_argument('--host')
p.add_argument('--port', type=int, help='TCP port; requires --host')
p.add_argument('--database', required=True)
a = p.parse_args()
if a.port is not None and not a.host:
    p.error('--port requires --host')
if a.port is not None and not 1 <= a.port <= 65535:
    p.error('--port must be between 1 and 65535')
cmd = [a.mysql, '--defaults-file=' + a.defaults_file, '--no-login-paths']
if a.socket:
    cmd.extend(['--protocol=socket', '--socket=' + a.socket])
else:
    cmd.extend(['--protocol=tcp', '--host=' + a.host])
    if a.port is not None:
        cmd.append('--port=' + str(a.port))
cmd.extend(['--batch', '--raw', '--skip-column-names',
            '--default-character-set=utf8mb4', '--database=' + a.database])
sql = pathlib.Path(__file__).with_name('001_erp_sku_identity.sql').read_text()
expected = '''CREATE TABLE `cocoflash_erp_sku_identity` (
  `sku_id` bigint unsigned NOT NULL,
  `erp_instance` varbinary(128) NOT NULL,
  `erp_sku_id` varbinary(255) NOT NULL,
  PRIMARY KEY (`sku_id`),
  UNIQUE KEY `uk_erp_instance_sku` (`erp_instance`,`erp_sku_id`),
  CONSTRAINT `fk_erp_identity_sku` FOREIGN KEY (`sku_id`) REFERENCES `yshop_store_product_attr_value` (`id`),
  CONSTRAINT `chk_erp_instance_nonempty` CHECK ((length(trim(`erp_instance`)) > 0)),
  CONSTRAINT `chk_erp_sku_nonempty` CHECK ((length(trim(`erp_sku_id`)) > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci'''
# MySQL environment variables can supply credentials or connection defaults.
# The explicitly selected file and transport are the only MySQL input sources.
client_env = {key: value for key, value in os.environ.items()
              if not key.upper().startswith('MYSQL_')}
proc = subprocess.run(cmd, env=client_env, input='SET SESSION sql_quote_show_create=1;\n' + sql + '\nSHOW CREATE TABLE `cocoflash_erp_sku_identity`;\n',
                      text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
if proc.returncode:
    sys.exit('Identity migration SQL failed: ' + proc.stderr.strip())
actual = proc.stdout.partition('\t')[2].strip()
# MySQL preserves identifier quoting in CHECK expressions at table creation.
# Normalize only backticks in those expressions, retaining every other byte.
def normalize_checks(ddl):
    def expression(line):
        head, marker, tail = line.partition(' CHECK ')
        if marker:
            tail = tail.replace('`erp_instance`', 'erp_instance').replace('`erp_sku_id`', 'erp_sku_id')
        return head + marker + tail
    return '\n'.join(expression(line) for line in ddl.splitlines())

if normalize_checks(actual) != normalize_checks(expected):
    diff = '\n'.join(difflib.unified_diff(expected.splitlines(), actual.splitlines(),
                                          fromfile='required', tofile='existing', lineterm=''))
    sys.exit('Incompatible ERP identity table; no repair was attempted. '
             'Back up and resolve the following schema differences before retrying:\n' + diff)
print('ERP identity schema matches required definition')
