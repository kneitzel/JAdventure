#!/bin/sh
set -eu

# Compose file-backed secrets retain the host file mode. Copy them as root into
# a private tmpfs directory readable by the database's unprivileged user.
secret_directory=/run/jadventure-private
install -d -o postgres -g postgres -m 0700 "$secret_directory"
install -o postgres -g postgres -m 0600 /run/secrets/postgres_owner "$secret_directory/postgres_owner"
install -o postgres -g postgres -m 0600 /run/secrets/jadventure_application "$secret_directory/jadventure_application"
export POSTGRES_PASSWORD_FILE="$secret_directory/postgres_owner"
exec /usr/local/bin/docker-entrypoint.sh "$@"
