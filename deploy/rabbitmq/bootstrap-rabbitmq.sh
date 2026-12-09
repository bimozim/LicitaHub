#!/bin/sh
set -eu
umask 077

password_file=/run/secrets/rabbitmq_password
if [ ! -r "$password_file" ]; then
  echo "RabbitMQ password secret is unavailable" >&2
  exit 1
fi
password=$(cat "$password_file")
case "$password" in
  ''|*[!A-Za-z0-9_-]*) echo "RabbitMQ secret must be a non-empty URL-safe random value" >&2; exit 1 ;;
esac

config=/tmp/licita-rabbitmq.conf
printf 'default_user = %s\ndefault_pass = %s\ndefault_vhost = %s\n' \
  "${RABBITMQ_DEFAULT_USER:?RABBITMQ_DEFAULT_USER is required}" \
  "$password" \
  "${RABBITMQ_DEFAULT_VHOST:?RABBITMQ_DEFAULT_VHOST is required}" > "$config"
chmod 600 "$config"
unset password
export RABBITMQ_CONFIG_FILE=/tmp/licita-rabbitmq
exec /usr/local/bin/docker-entrypoint.sh "$@"
