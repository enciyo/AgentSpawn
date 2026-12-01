#!/bin/sh
# One-time move of the single-user data in /root to the first admin's home.
#
# Before multi-user, every login and workspace lived under /root (the old Docker volumes). Now each
# app user has a home at /data/users/<id> that belongs to the Linux account as_u<id> (uid 10000 + id).
# This copies the old data into the home of user 1, the admin that ADMIN_USERNAME/ADMIN_PASSWORD
# create on an empty users table. Pass another user id as the first argument if the admin got one.
#
# Run it once, as root, inside the new server image, while the server is stopped:
#   docker compose build server
#   docker compose stop server
#   docker compose run --rm --no-deps server /app/scripts/migrate-root-to-admin.sh
#   docker compose up -d
# On start the server creates the account as_u1 and keeps the migrated home as it is.
# The old /root volumes are only read; remove them one release later.
set -eu

user_id="${1:-1}"
case "$user_id" in
    '' | *[!0-9]* | 0*) echo "usage: $0 [user id, default 1]" >&2; exit 2 ;;
esac
uid=$((10000 + user_id))
dest="${USERS_ROOT:-/data/users}/$user_id"

if [ "$(id -u)" -ne 0 ]; then
    echo "Run as root: the old data in /root is readable only by root." >&2
    exit 1
fi
if [ -e "$dest/.claude" ]; then
    echo "$dest/.claude already exists; nothing was migrated." >&2
    exit 1
fi

# Runs a command as the user's account, with the same setpriv flags the server uses.
as_user() {
    setpriv --reuid="$uid" --regid="$uid" --clear-groups --no-new-privs --inh-caps=-all -- \
        env -i HOME="$dest" PATH=/usr/local/bin:/usr/bin:/bin LANG=C.UTF-8 "$@"
}

# Root makes only the home itself (its parent is root-owned), like the server's provisioner.
mkdir -p "$dest"
chown "$uid:$uid" "$dest"
chmod 700 "$dest"

# Read as root, write as the user: every copied file is owned by the user (no chown -R needed),
# and a link the user may already have placed in the home cannot make root write outside it.
cd /root
set --
for path in .claude .claude.json .config/gh .config/cursor .cursor .agentspawn projects; do
    if [ -e "$path" ]; then
        set -- "$@" "$path"
    fi
done
if [ $# -eq 0 ]; then
    echo "Nothing to migrate in /root." >&2
    exit 1
fi
echo "Copying $* from /root to $dest"
tar -cf - "$@" | as_user tar -xpf - -C "$dest"

# The old compose set CLAUDE_CONFIG_DIR=/root/.claude, so .claude.json was kept inside that folder.
# Without the variable Claude reads ~/.claude.json.
if [ ! -e "$dest/.claude.json" ] && [ -e "$dest/.claude/.claude.json" ]; then
    as_user cp -p "$dest/.claude/.claude.json" "$dest/.claude.json"
fi

# Claude stores a chat's history in a folder named after its working directory:
# ~/.claude/projects/-root-projects-<chat> becomes ~/.claude/projects/-data-users-1-projects-<chat>.
new_prefix=$(printf '%s' "$dest/projects/" | tr -c 'A-Za-z0-9' '-')
for dir in "$dest"/.claude/projects/-root-projects-*; do
    [ -d "$dir" ] || continue
    target="$dest/.claude/projects/$new_prefix${dir##*/-root-projects-}"
    [ -e "$target" ] || as_user mv "$dir" "$target"
done

# A worktree's .git file and its record in the clone hold absolute paths
# (/root/projects/<chat>/.git, /root/.agentspawn/repos/<repo>/.git/worktrees/<id>);
# `git worktree repair` rewrites both sides. Each clone gets only its own worktrees, read from its
# records. git runs as the user, who cannot read /root, so nothing in the old volumes changes.
for repo in "$dest"/.agentspawn/repos/*; do
    set --
    for record in "$repo"/.git/worktrees/*; do
        [ -f "$record/gitdir" ] || continue
        old_dotgit=$(as_user cat "$record/gitdir")
        case "$old_dotgit" in
            /root/*) ;;
            *) continue ;;
        esac
        worktree="$dest/${old_dotgit#/root/}"
        worktree="${worktree%/.git}"
        if [ -f "$worktree/.git" ]; then
            set -- "$@" "$worktree"
        fi
    done
    if [ $# -gt 0 ]; then
        echo "Repairing $# worktree(s) of $repo"
        as_user git -C "$repo" worktree repair "$@"
    fi
done

echo "Done: $dest holds the old /root data, owned by $uid:$uid."
