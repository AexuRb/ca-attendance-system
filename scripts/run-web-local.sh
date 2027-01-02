#!/bin/sh
# Development only. No trust-store changes and no public listener.
set -eu
umask 077
cd "$(dirname "$0")/.."
test -f data/attendance.db && test ! -L data/attendance.db &&
    test "$(sqlite3 'file:data/attendance.db?mode=rw' 'pragma user_version')" = 14 || {
    echo '需要项目根目录已有的 V14 数据库。' >&2
    exit 1
}
target="$PWD/backend/target"
tls="$target/local-https"
mkdir -p "$tls"
if ! test -s "$tls/key.pem" || ! openssl x509 -checkend 86400 -noout -in "$tls/cert.pem" >/dev/null 2>&1; then
    cat >"$tls/openssl.cnf" <<'CONF'
[req]
distinguished_name = dn
x509_extensions = local
prompt = no
[dn]
CN = 127.0.0.1
[local]
subjectAltName = IP:127.0.0.1
basicConstraints = critical,CA:FALSE
extendedKeyUsage = serverAuth
CONF
    openssl req -newkey rsa:2048 -nodes -x509 -days 30 -config "$tls/openssl.cnf" -keyout "$tls/key.pem" -out "$tls/cert.pem"
fi
(cd backend && mvn -o -q compile dependency:build-classpath -Dmdep.outputFile=target/live.cp -DincludeScope=runtime)
(cd frontend && npm run build -- --config web/vite.config.js)
export APP_ROOT="$PWD" APP_WEB_ORIGIN=https://127.0.0.1:8080 APP_WEB_TRUST_LOCAL_PROXY=false
unset INITIAL_ADMIN_ACCOUNT INITIAL_ADMIN_STUDENT_NO INITIAL_ADMIN_PASSWORD
exec java -Duser.timezone=Asia/Shanghai -cp "$target/classes:$target/web-resources:$(cat "$target/live.cp")" \
    com.ca.attendance.AttendanceApplication --spring.profiles.active=web --app.web.ui=true \
    --server.address=127.0.0.1 --server.port=8080 --server.ssl.enabled=true \
    "--server.ssl.certificate=file:$tls/cert.pem" "--server.ssl.certificate-private-key=file:$tls/key.pem"
