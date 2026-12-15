#!/usr/bin/env bash
# Uploads dist/ to https://unmb.pw/shadesofjay/. Run ./build.sh first.
set -euo pipefail
cd "$(dirname "$0")"

remote_host="${REMOTE_HOST:-unmb}"
remote_path="${REMOTE_PATH:-/var/www/htdocs/unmb.pw/shadesofjay}"
remote_owner="${REMOTE_OWNER:-www:daemon}"

[ -f dist/index.html ] || { echo "dist/index.html is missing, run ./build.sh" >&2; exit 1; }

ssh "$remote_host" "mkdir -p '$remote_path'"
rsync --archive --verbose --compress --delete \
  --no-owner --no-group --no-perms \
  --chmod=Du=rwx,Dg=rx,Do=rx,Fu=rw,Fg=r,Fo=r \
  dist/ "${remote_host}:${remote_path}/"
ssh "$remote_host" "chown -R ${remote_owner} '$remote_path'"
