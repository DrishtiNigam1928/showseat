#!/usr/bin/env bash
# Asks the database itself whether any seat has more than one active booking.
# Run after loadtest/hold-race.js. Needs the docker compose stack to be running.
set -euo pipefail
cd "$(dirname "$0")/.."

PASSWORD="${MYSQL_ROOT_PASSWORD:-rootpass}"
mysql_q() {
  docker compose exec -T -e MYSQL_PWD="$PASSWORD" mysql mysql -uroot showseat -e "$1"
}

echo "Active bookings per seat (a seat must never show more than 1):"
mysql_q "SELECT seat_id, status, COUNT(*) AS bookings
         FROM bookings WHERE active_seat_id IS NOT NULL
         GROUP BY seat_id, status ORDER BY bookings DESC, seat_id LIMIT 15;"

DOUBLES=$(docker compose exec -T -e MYSQL_PWD="$PASSWORD" mysql mysql -N -uroot showseat -e \
  "SELECT seat_id FROM bookings WHERE active_seat_id IS NOT NULL GROUP BY seat_id HAVING COUNT(*) > 1;")

if [ -z "$DOUBLES" ]; then
  echo
  echo "OK: no seat has more than one active booking."
else
  echo
  echo "FAIL: these seats are double booked:"
  echo "$DOUBLES"
  exit 1
fi
