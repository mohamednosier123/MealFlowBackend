#!/usr/bin/env sh
# Resets the demo company to a clean state: see scripts/demo-reset.sql for exactly what goes and what stays.
# Needs java on the PATH and the postgres driver (maven puts it in ~/.m2 after a build).
set -eu
cd "$(dirname "$0")/.."
PG_JAR="${PG_JAR:-$(find "${HOME}/.m2" -name 'postgresql-*.jar' 2>/dev/null | head -1)}"
[ -n "${PG_JAR}" ] || { echo "no postgres driver found; set PG_JAR to the postgresql-*.jar"; exit 1; }
: "${DB_URL:?set DB_URL, for example jdbc:postgresql://host:port/db?sslmode=require}"
: "${DB_USER:?set DB_USER}" ; : "${DB_PASSWORD:?set DB_PASSWORD}"
mkdir -p /tmp/demo-reset-classes
javac -d /tmp/demo-reset-classes scripts/DemoReset.java
java -cp "/tmp/demo-reset-classes:${PG_JAR}" DemoReset
