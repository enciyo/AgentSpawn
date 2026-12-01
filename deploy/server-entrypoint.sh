#!/bin/sh
# Runs as root before the server (and before any `docker compose run` command).
#
# The users root (/data/users) must stay root-owned with mode 755. If a user account could write
# there, it could replace another user's home with a link to a directory of its choice, and the
# server (root) would then chown that target to the other user. A new volume or a bind mount can
# come up with another owner or mode, so this is applied on every start.
set -eu

users_root="${USERS_ROOT:-/data/users}"
mkdir -p "$users_root"
chown root:root "$users_root"
chmod 755 "$users_root"

exec "$@"
