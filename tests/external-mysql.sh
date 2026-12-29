#!/usr/bin/env bash
# CI only. Reuse the running test database service, with a new schema and a non-default login.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${COMPOSE_FILE:-}" == "compose.server.yaml:tests/compose.simulated.yaml" ]]
work=$(mktemp -d)
cp deploy/external-mysql/{compose.yaml,env.example,bootstrap.sql} devdeck.jar "$work/"
chmod 644 "$work/devdeck.jar"
network=$(docker inspect --format '{{range .NetworkSettings.Networks}}{{.NetworkID}}{{end}}' "$(docker compose ps -q mysql)")
network=$(docker network inspect -f '{{.Name}}' "$network")
password=$(openssl rand -hex 24)
echo "::add-mask::$password"
sed -e 's/192\.0\.2\.10/%/g' -e 's/\bdevdeck\b/decktest/g' \
    -e "s/IDENTIFIED BY RANDOM PASSWORD/IDENTIFIED BY '$password'/" "$work/bootstrap.sql" |
  docker compose exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql'
export DB_PASSWORD="$password"
cd "$work"
unset COMPOSE_FILE
cat > compose.override.yaml <<YAML
networks:
  default:
    external: true
    name: "$network"
YAML
sed -e 's/mysql.intra.example:3306\/devdeck/mysql:3306\/decktest/' \
    -e 's/VERIFY_IDENTITY/REQUIRED/' -e 's/DEVDECK_PORT=8080/DEVDECK_PORT=18080/' env.example > .env
trap 'docker compose logs --tail 60 server; docker compose down' EXIT
test "$(docker compose config --services)" = server
docker compose up -d --wait --wait-timeout 150
export SIMULATED_UPSTREAM=false TEST_URL=http://127.0.0.1:18080/
node "$GITHUB_WORKSPACE/tests/server.mjs"
docker compose down
docker compose up -d --wait --wait-timeout 150
curl -fsS "${TEST_URL}api/health" | grep -q UP
