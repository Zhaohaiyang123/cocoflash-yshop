#!/bin/sh
set -eu
: "${PORT_TEST_DEPS:?Set PORT_TEST_DEPS to the local test dependency directory}"
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT HUP INT TERM
classes=$(find yshop-drink-boot3 -path '*/target/classes' -type d | paste -sd ':' -)
classes="${PORT_TEST_OVERRIDE:+$PORT_TEST_OVERRIDE:}$classes"
javac -cp "$classes:$PORT_TEST_DEPS/*" -d "$build" tests/jky_supplier_port/PortAudit.java
java -cp "$build:$classes:$PORT_TEST_DEPS/*" PortAudit yshop-drink-boot3/sql/cocoflash "$@"
