#!/bin/bash
set -euo pipefail
umask 077

# Production deployment: build on the MacBook Pro, run the full stack on the iMac.
# The iMac hosts Spring Boot, MySQL, and NGINX. Existing transportation sites are
# preserved; Airport Shuttle gets its own hostname and NGINX server block.

PROJECT_ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$PROJECT_ROOT"

IMAC_HOST="${IMAC_HOST:-10.0.0.26}"
IMAC_PORT="${IMAC_PORT:-22}"
IMAC_LOGIN_FILE="${IMAC_LOGIN_FILE:-$HOME/imac.login}"
IMAC_PASSWORD="${IMAC_PASSWORD:-}"
REMOTE_ROOT="${REMOTE_ROOT:-/Users/youssoufdiarra/airport-shuttle}"
NGINX_ROOT="${NGINX_ROOT:-/usr/local/etc/nginx/airport-shuttle}"
NGINX_CONF="${NGINX_CONF:-/usr/local/etc/nginx/conf/airport-shuttle.conf}"
NGINX_BIN="${NGINX_BIN:-/usr/local/bin/nginx}"
SERVER_NAME="${SERVER_NAME:-managetransportation.com}"
BACKEND_PORT="${BACKEND_PORT:-8088}"
JAVA_HOME_REMOTE="${JAVA_HOME_REMOTE:-/Users/youssoufdiarra/tms/runtime/jdk-17.0.19+10/Contents/Home}"
JAVA_BIN="${JAVA_BIN:-$JAVA_HOME_REMOTE/bin/java}"
# Keep Airport Shuttle isolated from the existing TMS database. Set this only
# for an intentional shared-database test; production defaults to its own DB.
USE_EXISTING_TMS_DB="${USE_EXISTING_TMS_DB:-false}"
TMS_DATABASE_NAME="${TMS_DATABASE_NAME:-tms}"
MYSQL_ADMIN_USER="${MYSQL_ADMIN_USER:-root}"
MYSQL_ADMIN_PASSWORD="${MYSQL_ADMIN_PASSWORD:-}"

if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi

DB_NAME="${DB_NAME:-airport_shuttle}"
DB_USER="${DB_USER:-airport_shuttle}"
DB_PASSWORD="${DB_PASSWORD:-}"
SEED_DEMO=false
DEMO_PASSWORD=""
FIREBASE_ORIGINS="${FIREBASE_ORIGINS:-https://airport-shuttle-passenger-ui.web.app,https://airport-shuttle-passenger-ui.firebaseapp.com,https://airport-shuttle-dispatcher-ui.web.app,https://airport-shuttle-dispatcher-ui.firebaseapp.com,https://airport-shuttle-driver-ui.web.app,https://airport-shuttle-driver-ui.firebaseapp.com,https://passenger.managetransportation.com,https://dispatcher.managetransportation.com,https://driver.managetransportation.com}"
EMAIL_ENABLED="${EMAIL_ENABLED:-false}"
SMTP_HOST="${SMTP_HOST:-smtp.gmail.com}"
SMTP_PORT="${SMTP_PORT:-587}"
SMTP_USERNAME="${SMTP_USERNAME:-dyoussouf12@gmail.com}"
SMTP_PASSWORD="${SMTP_PASSWORD:-}"
SMTP_AUTH="${SMTP_AUTH:-true}"
SMTP_STARTTLS="${SMTP_STARTTLS:-true}"
SMTP_FROM="${SMTP_FROM:-dyoussouf12@gmail.com}"
APP_PUBLIC_URL="${PRODUCTION_APP_PUBLIC_URL:-https://airport-shuttle-passenger-ui.web.app}"
PASSENGER_PUBLIC_URL="${PRODUCTION_PASSENGER_PUBLIC_URL:-https://airport-shuttle-passenger-ui.web.app}"
DISPATCHER_PUBLIC_URL="${PRODUCTION_DISPATCHER_PUBLIC_URL:-https://airport-shuttle-dispatcher-ui.web.app}"
DRIVER_PUBLIC_URL="${PRODUCTION_DRIVER_PUBLIC_URL:-https://airport-shuttle-driver-ui.web.app}"

for url in "$APP_PUBLIC_URL" "$PASSENGER_PUBLIC_URL" "$DRIVER_PUBLIC_URL" "$DISPATCHER_PUBLIC_URL"; do
  [[ "$url" =~ ^https://[A-Za-z0-9.-]+(/[^[:space:]]*)?$ ]] || { echo "Invalid production app URL" >&2; exit 1; }
done
if [ -z "$IMAC_PASSWORD" ] && [ -f "$IMAC_LOGIN_FILE" ]; then
  IMAC_PASSWORD="$(awk -F'is:' '/The password is:/ {gsub(/^[ \t]+|[ \t]+$/, "", $2); print $2; exit}' "$IMAC_LOGIN_FILE")"
fi

if [ "$USE_EXISTING_TMS_DB" != "true" ] && [ -z "$MYSQL_ADMIN_PASSWORD" ] && [ -f "$IMAC_LOGIN_FILE" ]; then
  MYSQL_ADMIN_PASSWORD="$(awk -F': ' '/password which is/ {gsub(/^[ \t]+|[ \t]+$/, "", $2); print $2; exit}' "$IMAC_LOGIN_FILE")"
fi

if [ "$USE_EXISTING_TMS_DB" != "true" ] && [ -z "$MYSQL_ADMIN_PASSWORD" ] && [ -t 0 ]; then
  read -r -s -p "iMac MySQL administrator password: " MYSQL_ADMIN_PASSWORD
  printf '\n'
fi

require_command() {
  command -v "$1" >/dev/null 2>&1 || { echo "Missing required command: $1" >&2; exit 1; }
}

require_command npm
require_command tar
require_command expect

if [ -z "$IMAC_PASSWORD" ]; then
  echo "IMAC_PASSWORD is required, or provide $IMAC_LOGIN_FILE." >&2
  exit 1
fi
if [ "$USE_EXISTING_TMS_DB" != "true" ] && [ -z "$DB_PASSWORD" ]; then
  echo "DB_PASSWORD is required in .env or the environment." >&2
  exit 1
fi
if [ "$USE_EXISTING_TMS_DB" != "true" ] && [ -z "$MYSQL_ADMIN_PASSWORD" ]; then
  echo "MYSQL_ADMIN_PASSWORD is required to provision the iMac MySQL database." >&2
  echo "It is intentionally not stored in the repository." >&2
  exit 1
fi

run_ssh() {
  local remote_command="$1"
  IMAC_PASSWORD="$IMAC_PASSWORD" expect -f - "$IMAC_PORT" "$IMAC_HOST" "$remote_command" <<'EOF'
set timeout -1
log_user 0
set port [lindex $argv 0]
set host [lindex $argv 1]
set remote_command [lindex $argv 2]
spawn ssh -tt -p $port -o StrictHostKeyChecking=accept-new $host $remote_command
expect {
  -re {[Pp]assword:} {send -- "$env(IMAC_PASSWORD)\r"; log_user 1; exp_continue}
  eof {catch wait result; exit [lindex $result 3]}
}
EOF
}

run_scp() {
  local source_path="$1"
  local target_path="$2"
  IMAC_PASSWORD="$IMAC_PASSWORD" expect -f - "$IMAC_PORT" "$source_path" "$IMAC_HOST:$target_path" <<'EOF'
set timeout -1
log_user 0
set port [lindex $argv 0]
set source_path [lindex $argv 1]
set target_path [lindex $argv 2]
spawn scp -P $port -o StrictHostKeyChecking=accept-new $source_path $target_path
expect {
  -re {[Pp]assword:} {send -- "$env(IMAC_PASSWORD)\r"; log_user 1; exp_continue}
  eof {catch wait result; exit [lindex $result 3]}
}
EOF
}

shell_quote() {
  printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\''/g")"
}

sql_quote() {
  printf "'%s'" "$(printf '%s' "$1" | sed "s/'/''/g")"
}

echo "Building Airport Shuttle locally..."
npm run build

STAGING="$(mktemp -d /tmp/airport-shuttle-deploy.XXXXXX)"
cleanup() { rm -rf "$STAGING"; }
trap cleanup EXIT

for role in passenger dispatcher driver; do
  tar -C "$role-ui/dist/browser" -czf "$STAGING/$role.tgz" .
done

BACKEND_JAR="airport-shuttle-ws/target/airport-shuttle-ws-1.0.0.jar"
if [ ! -f "$BACKEND_JAR" ]; then
  echo "Backend jar was not produced: $BACKEND_JAR" >&2
  exit 1
fi

cat > "$STAGING/backend.env" <<EOF
DB_NAME=$(shell_quote "$DB_NAME")
DB_URL=$(shell_quote "jdbc:mysql://127.0.0.1:3306/$DB_NAME?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true")
DB_USER=$(shell_quote "$DB_USER")
DB_PASSWORD=$(shell_quote "$DB_PASSWORD")
PORT=$(shell_quote "$BACKEND_PORT")
BIND_ADDRESS='127.0.0.1'
COOKIE_SECURE='true'
COOKIE_SAME_SITE='none'
APP_CORS_ALLOWED_ORIGINS=$(shell_quote "$FIREBASE_ORIGINS")
SEED_DEMO=$(shell_quote "$SEED_DEMO")
DEMO_PASSWORD=$(shell_quote "$DEMO_PASSWORD")
EMAIL_ENABLED=$(shell_quote "$EMAIL_ENABLED")
SMTP_HOST=$(shell_quote "$SMTP_HOST")
SMTP_PORT=$(shell_quote "$SMTP_PORT")
SMTP_USERNAME=$(shell_quote "$SMTP_USERNAME")
SMTP_PASSWORD=$(shell_quote "$SMTP_PASSWORD")
SMTP_AUTH=$(shell_quote "$SMTP_AUTH")
SMTP_STARTTLS=$(shell_quote "$SMTP_STARTTLS")
SMTP_FROM=$(shell_quote "$SMTP_FROM")
APP_PUBLIC_URL=$(shell_quote "$APP_PUBLIC_URL")
PASSENGER_PUBLIC_URL=$(shell_quote "$PASSENGER_PUBLIC_URL")
DISPATCHER_PUBLIC_URL=$(shell_quote "$DISPATCHER_PUBLIC_URL")
DRIVER_PUBLIC_URL=$(shell_quote "$DRIVER_PUBLIC_URL")
EOF

cat > "$STAGING/start-backend.sh" <<EOF
#!/bin/bash
set -euo pipefail
APP_DIR=$(shell_quote "$REMOTE_ROOT/backend")
JAVA_BIN=$(shell_quote "$JAVA_BIN")
PID_FILE="\$APP_DIR/backend.pid"
set -a
. "\$APP_DIR/backend.env"
if [ -r "\$APP_DIR/shuttle-fcm.json" ]; then SHUTTLE_FCM_KEY="\$APP_DIR/shuttle-fcm.json"; fi
set +a
if [ -f "\$PID_FILE" ] && kill -0 "\$(cat "\$PID_FILE")" 2>/dev/null; then
  old_pid="\$(cat "\$PID_FILE")"
  case "\$(ps -p "\$old_pid" -o command=)" in
    *"\$APP_DIR/airport-shuttle-ws.jar"*) kill -TERM "\$old_pid" ;;
    *) echo "Unexpected backend PID. Aborting." >&2; exit 1 ;;
  esac
  for i in {1..40}; do kill -0 "\$old_pid" 2>/dev/null || break; sleep 1; done
  if kill -0 "\$old_pid" 2>/dev/null; then echo "Backend still shutting down." >&2; exit 1; fi
fi
cd "\$APP_DIR"
export SHUTTLE_LOG="\$APP_DIR/application.log"
nohup /bin/bash "\$APP_DIR/supervise-backend.sh" "\$JAVA_BIN" "\$APP_DIR/airport-shuttle-ws.jar" > "\$APP_DIR/backend.log" 2>&1 < /dev/null &
echo "\$!" > "\$PID_FILE"
for attempt in {1..30}; do
  if curl -fsS "http://127.0.0.1:\${PORT}/api/health" >/dev/null; then
    echo "Airport Shuttle backend started on port \${PORT}"
    exit 0
  fi
  sleep 2
done
kill -TERM "\$(cat "\$PID_FILE")" 2>/dev/null || true
tail -n 60 "\$APP_DIR/backend.log" >&2
exit 1
EOF
chmod 700 "$STAGING/start-backend.sh"

cat > "$STAGING/prepare-existing-db-env.sh" <<EOF
#!/bin/bash
set -euo pipefail
APP_DIR=$(shell_quote "$REMOTE_ROOT/backend")
TMS_DATABASE_NAME=$(shell_quote "$TMS_DATABASE_NAME")
pid="\$(pgrep -f 'tms.jar' | head -1 || true)"
if [ -z "\$pid" ]; then
  echo "The existing TMS backend is not running; cannot reuse its MySQL credentials." >&2
  exit 1
fi
read_env() {
  ps eww "\$pid" | tr ' ' '\\n' | awk -F= -v key="\$1" '\$1 == key {print substr(\$0, index(\$0, "=") + 1); exit}'
}
db_user="\$(read_env SPRING_DATASOURCE_USERNAME)"
db_password="\$(read_env SPRING_DATASOURCE_PASSWORD)"
if [ -z "\$db_user" ] || [ -z "\$db_password" ]; then
  echo "The existing TMS backend did not expose MySQL credentials." >&2
  exit 1
fi
printf 'DB_URL=%q\\n' "jdbc:mysql://127.0.0.1:3306/\$TMS_DATABASE_NAME?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true" > "\$APP_DIR/backend.env"
printf 'DB_USER=%q\\n' "\$db_user" >> "\$APP_DIR/backend.env"
printf 'DB_PASSWORD=%q\\n' "\$db_password" >> "\$APP_DIR/backend.env"
printf 'PORT=%q\\n' '$BACKEND_PORT' >> "\$APP_DIR/backend.env"
printf 'BIND_ADDRESS=%q\\n' '127.0.0.1' >> "\$APP_DIR/backend.env"
printf 'COOKIE_SECURE=true\nCOOKIE_SAME_SITE=none\n' >> "\$APP_DIR/backend.env"
printf 'APP_CORS_ALLOWED_ORIGINS=%q\n' $(shell_quote "$FIREBASE_ORIGINS") >> "\$APP_DIR/backend.env"
printf 'SEED_DEMO=%q\\n' '$SEED_DEMO' >> "\$APP_DIR/backend.env"
printf 'DEMO_PASSWORD=%q\\n' '$DEMO_PASSWORD' >> "\$APP_DIR/backend.env"
printf 'EMAIL_ENABLED=%q\\n' $(shell_quote "$EMAIL_ENABLED") >> "\$APP_DIR/backend.env"
printf 'SMTP_HOST=%q\\n' $(shell_quote "$SMTP_HOST") >> "\$APP_DIR/backend.env"
printf 'SMTP_PORT=%q\\n' $(shell_quote "$SMTP_PORT") >> "\$APP_DIR/backend.env"
printf 'SMTP_USERNAME=%q\\n' $(shell_quote "$SMTP_USERNAME") >> "\$APP_DIR/backend.env"
printf 'SMTP_PASSWORD=%q\\n' $(shell_quote "$SMTP_PASSWORD") >> "\$APP_DIR/backend.env"
printf 'SMTP_AUTH=%q\\n' $(shell_quote "$SMTP_AUTH") >> "\$APP_DIR/backend.env"
printf 'SMTP_STARTTLS=%q\\n' $(shell_quote "$SMTP_STARTTLS") >> "\$APP_DIR/backend.env"
printf 'SMTP_FROM=%q\\n' $(shell_quote "$SMTP_FROM") >> "\$APP_DIR/backend.env"
printf 'APP_PUBLIC_URL=%q\\n' $(shell_quote "$APP_PUBLIC_URL") >> "\$APP_DIR/backend.env"
printf 'PASSENGER_PUBLIC_URL=%q\\n' $(shell_quote "$PASSENGER_PUBLIC_URL") >> "\$APP_DIR/backend.env"
printf 'DISPATCHER_PUBLIC_URL=%q\\n' $(shell_quote "$DISPATCHER_PUBLIC_URL") >> "\$APP_DIR/backend.env"
printf 'DRIVER_PUBLIC_URL=%q\\n' $(shell_quote "$DRIVER_PUBLIC_URL") >> "\$APP_DIR/backend.env"
chmod 600 "\$APP_DIR/backend.env"
EOF
chmod 700 "$STAGING/prepare-existing-db-env.sh"

cat > "$STAGING/db-setup.sql" <<EOF
CREATE DATABASE IF NOT EXISTS \`$DB_NAME\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS $(sql_quote "$DB_USER")@'localhost' IDENTIFIED BY $(sql_quote "$DB_PASSWORD");
ALTER USER $(sql_quote "$DB_USER")@'localhost' IDENTIFIED BY $(sql_quote "$DB_PASSWORD");
GRANT ALL PRIVILEGES ON \`$DB_NAME\`.* TO $(sql_quote "$DB_USER")@'localhost';
FLUSH PRIVILEGES;
EOF

cat > "$STAGING/airport-shuttle.conf" <<EOF
server {
    listen 80;
    listen [::]:80;
    server_name $SERVER_NAME www.$SERVER_NAME;
    # The HTTPS edge can forward to the HTTP listener. Avoid redirecting it back to itself.
    if (\$http_x_forwarded_proto != https) { return 308 https://$SERVER_NAME\$request_uri; }
    location / {
        proxy_pass https://127.0.0.1:443;
        proxy_ssl_server_name on;
        proxy_ssl_name $SERVER_NAME;
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_buffering off;
    }
}

server {
    listen 443 ssl;
    listen [::]:443 ssl;
    server_name $SERVER_NAME www.$SERVER_NAME;

    ssl_certificate /usr/local/etc/nginx/cert.pem;
    ssl_certificate_key /usr/local/etc/nginx/cert.key;
    ssl_session_cache shared:SSL:10m;
    ssl_session_timeout 10m;
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_prefer_server_ciphers on;

    gzip on;
    gzip_vary on;
    gzip_min_length 1024;
    gzip_comp_level 5;
    gzip_types text/css application/javascript text/javascript application/json image/svg+xml;
    # Cache only Angular content-hashed files. Revalidate HTML and runtime configuration.
    location ~ "^/(passenger|dispatcher|driver)/[A-Za-z0-9_-]+-[A-Z0-9]{8}\\.(js|css)\$" {
        root $NGINX_ROOT;
        try_files \$uri =404;
        add_header Cache-Control "public, max-age=31536000, immutable";
    }

    location = / {
        return 302 /passenger/;
    }

    location /api/ {
        proxy_pass http://127.0.0.1:$BACKEND_PORT;
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
    }

    location /passenger/ {
        root $NGINX_ROOT;
        add_header Cache-Control "no-cache";
        try_files \$uri \$uri/ /passenger/index.html;
    }

    location /dispatcher/ {
        root $NGINX_ROOT;
        add_header Cache-Control "no-cache";
        try_files \$uri \$uri/ /dispatcher/index.html;
    }

    location /driver/ {
        root $NGINX_ROOT;
        add_header Cache-Control "no-cache";
        try_files \$uri \$uri/ /driver/index.html;
    }

    location / {
        add_header Cache-Control "no-cache";
        root $NGINX_ROOT/passenger;
        try_files \$uri \$uri/ /passenger/index.html;
    }
}
EOF

cat > "$STAGING/replace-root-server.awk" <<'AWK'
function brace_delta(s, opens, closes) {
    opens = gsub(/\{/, "", s)
    closes = gsub(/\}/, "", s)
    return opens - closes
}

BEGIN {
    in_server = 0
    depth = 0
    skip = 0
    buffer = ""
}

{
    if (!in_server && $0 ~ /^[[:space:]]*server[[:space:]]*\{/) {
        in_server = 1
        depth = 1
        skip = 0
        buffer = $0 "\n"
        next
    }
    if (in_server) {
        buffer = buffer $0 "\n"
        if ($0 ~ /server_name[[:space:]]+/ && $0 ~ target) skip = 1
        depth += brace_delta($0)
        if (depth == 0) {
            if (!skip) printf "%s", buffer
            in_server = 0
            buffer = ""
        }
        next
    }
    print
}
AWK

cat > "$STAGING/insert-nginx-include.awk" <<'AWK'
BEGIN { inserted = 0 }
{
    if (!inserted && $0 ~ /^http[[:space:]]*\{/) {
        print
        print "    include " include ";"
        inserted = 1
        next
    }
    print
}
AWK

echo "Preparing iMac application directories..."
run_ssh "mkdir -p '$REMOTE_ROOT/backend' '$REMOTE_ROOT/frontend' '$REMOTE_ROOT/db'"
# Never truncate the files used by a running JVM or its supervisor.
release="$REMOTE_ROOT/backend/${STAGING##*/}"
run_scp "$BACKEND_JAR" "$release.jar"
run_scp "scripts/supervise-backend.sh" "$release.sh"
run_scp "$STAGING/start-backend.sh" "$REMOTE_ROOT/backend/start-backend.sh"
if [ "$USE_EXISTING_TMS_DB" = "true" ]; then
  run_scp "$STAGING/prepare-existing-db-env.sh" "$REMOTE_ROOT/backend/prepare-existing-db-env.sh"
else
  run_scp "$STAGING/backend.env" "$REMOTE_ROOT/backend/backend.env"
  run_scp "$STAGING/db-setup.sql" "$REMOTE_ROOT/db/db-setup.sql"
fi
run_scp "$STAGING/airport-shuttle.conf" "$REMOTE_ROOT/airport-shuttle.conf"
run_scp "$STAGING/replace-root-server.awk" "$REMOTE_ROOT/replace-root-server.awk"
run_scp "$STAGING/insert-nginx-include.awk" "$REMOTE_ROOT/insert-nginx-include.awk"
for role in passenger dispatcher driver; do
  run_scp "$STAGING/$role.tgz" "$REMOTE_ROOT/frontend/$role.tgz"
done

if [ "$USE_EXISTING_TMS_DB" = "true" ]; then
  echo "Reusing the existing iMac TMS MySQL database and account..."
  DB_PREPARE_CMD="chmod 700 '$REMOTE_ROOT/backend/prepare-existing-db-env.sh'; '$REMOTE_ROOT/backend/prepare-existing-db-env.sh'"
else
  MYSQL_ADMIN_PASSWORD_Q="$(shell_quote "$MYSQL_ADMIN_PASSWORD")"
  echo "Provisioning iMac MySQL database and user..."
  DB_PREPARE_CMD="MYSQL_PWD=$MYSQL_ADMIN_PASSWORD_Q /usr/local/mysql/bin/mysql -h 127.0.0.1 -P 3306 -u $(shell_quote "$MYSQL_ADMIN_USER") < '$REMOTE_ROOT/db/db-setup.sql'"
fi

echo "Installing backend and web interfaces on the iMac..."
run_ssh "set -e; test -x '$JAVA_BIN'; $DB_PREPARE_CMD; mv '$release.sh' '$REMOTE_ROOT/backend/supervise-backend.sh'; mv '$release.jar' '$REMOTE_ROOT/backend/airport-shuttle-ws.jar'; chmod 700 '$REMOTE_ROOT/backend/start-backend.sh'; '$REMOTE_ROOT/backend/start-backend.sh'; sudo mkdir -p '$NGINX_ROOT'/passenger '$NGINX_ROOT'/dispatcher '$NGINX_ROOT'/driver; for role in passenger dispatcher driver; do sudo find '$NGINX_ROOT/'\$role -mindepth 1 -maxdepth 1 -exec rm -rf {} +; sudo tar -C '$NGINX_ROOT/'\$role -xzf '$REMOTE_ROOT/frontend/'\$role.tgz; sudo chmod -R a+rX '$NGINX_ROOT/'\$role; done; sudo mkdir -p '$(dirname "$NGINX_CONF")'; sudo cp '$REMOTE_ROOT/airport-shuttle.conf' '$NGINX_CONF'; awk -v target='$SERVER_NAME' -f '$REMOTE_ROOT/replace-root-server.awk' /usr/local/etc/nginx/nginx.conf > '$REMOTE_ROOT/nginx.conf.tmp'; sudo cp '$REMOTE_ROOT/nginx.conf.tmp' /usr/local/etc/nginx/nginx.conf; if ! grep -Fq '$NGINX_CONF' /usr/local/etc/nginx/nginx.conf; then awk -v include='$NGINX_CONF' -f '$REMOTE_ROOT/insert-nginx-include.awk' /usr/local/etc/nginx/nginx.conf > '$REMOTE_ROOT/nginx.conf.tmp'; sudo cp '$REMOTE_ROOT/nginx.conf.tmp' /usr/local/etc/nginx/nginx.conf; fi; sudo '$NGINX_BIN' -t -c /usr/local/etc/nginx/nginx.conf; sudo '$NGINX_BIN' -s reload -c /usr/local/etc/nginx/nginx.conf"

echo "Airport Shuttle production deployment completed on the iMac."
echo "Backend: https://$SERVER_NAME/api/health"
echo "Passenger: https://$SERVER_NAME/passenger/"
echo "Dispatcher: https://$SERVER_NAME/dispatcher/"
echo "Driver: https://$SERVER_NAME/driver/"
echo "The existing $SERVER_NAME root site was replaced as requested."
