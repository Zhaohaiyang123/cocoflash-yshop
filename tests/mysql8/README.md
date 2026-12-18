# MySQL 8 integration check

Use a disposable, isolated MySQL 8 server with socket access as root. Never point
this test at a shared or production server: it creates and drops two random test
schemas. The test imports the stock dump only into those empty schemas, then
applies the increment. The second schema is the populated upgrade baseline; the
stock dump is never re-applied after the baseline is established.

```sh
python3 tests/mysql8/verify.py --mysql /path/to/mysql --socket /path/to/private.sock --tcp-port 45497
```

For an existing installation, back up and validate the backup first; apply the supported entry after the upstream schema:

```sh
python3 yshop-drink-boot3/sql/cocoflash/apply_identity.py --mysql /path/to/mysql --defaults-file /private/path/client.cnf --socket /path/to/socket --database database_name
```

The private client option file uses `[client]` with `user` and `password`;
restrict it to its owner (mode 0600). The command disables ambient MySQL login paths; credentials must be in this
explicit file; inherited `MYSQL_*` environment variables are removed from the
client process. The optional test `--tcp-port` must be the isolated server port.
Use either `--socket PATH` or
`--host HOST --port PORT` for TCP. Never put a password in command arguments.
A scoped migration account needs CREATE on the target database and REFERENCES
on `yshop_store_product_attr_value`; retain the ability to inspect the new
table through those grants. The account need not be root.

The entry validates the complete MySQL 8.4.7 `SHOW CREATE TABLE` definition and
stops with a schema diff on drift. It never repairs an incompatible table. Other
MySQL 8 versions may render definitions differently and fail closed. Do not
apply the SQL file directly as a deployment entry. The increment does not infer identities for existing SKUs. Store the
actual ERP instance and SKU identifiers exactly as received, only after the
external contract and mapping have been verified. It does not synchronize data.

Every future writer must use strict SQL mode, for example set `SESSION sql_mode`
to include `STRICT_ALL_TABLES`, validate both identifiers as 1–128 and 1–255
bytes respectively before writing, and handle SQL errors. The migration does not
control other clients or prevent their non-strict truncation.
