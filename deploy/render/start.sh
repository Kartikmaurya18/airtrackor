#!/bin/bash
# Runs the backend and Caddy in one container; if either stops, the container stops and Render restarts it.
set -u
java -jar /app/app.jar &
caddy run --config /etc/caddy/Caddyfile --adapter caddyfile &
wait -n
status=$?
echo "a process exited (status $status); stopping the container" >&2
kill 0 2>/dev/null
exit "$status"
