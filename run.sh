#!/bin/sh
set -eu

cd "$(dirname "$0")"
elasticsearch=http://127.0.0.1:19200
connector=zigcdc-demo-cdc
export ZIG_CDC_SOURCE="${ZIG_CDC_SOURCE:-../mysql-listener}"

sql() {
    docker compose exec -T -e MYSQL_PWD=root mysql mysql -uroot -N -e "$1"
}

tables_are_empty() {
    [ "$(sql 'SELECT EXISTS(SELECT 1 FROM directory.links) + EXISTS(SELECT 1 FROM directory.categories)')" = 0 ]
}

connector_log() {
    docker logs --since "$(docker inspect -f '{{.State.StartedAt}}' "$connector")" "$connector" 2>&1
}

load_when_empty() {
    tables_are_empty && [ -f load/load.sh ] || return 0

    docker compose rm --stop --force app cdc
    docker volume rm --force zigcdc-demo_cdc-state > /dev/null
    curl -fsS -X DELETE "$elasticsearch/categories,links?ignore_unavailable=true" > /dev/null
    sh load/load.sh "$@"
}

create_missing_indices() {
    for index in categories links; do
        curl -fs -I "$elasticsearch/$index" > /dev/null && continue

        curl -fsS -X PUT -H 'content-type: application/json' --data-binary "@elasticsearch/$index.json" \
            "$elasticsearch/$index" > /dev/null
    done
}

wait_until_streaming() {
    until connector_log | grep -q 'streaming include='; do
        if [ "$(docker inspect -f '{{.RestartCount}}' "$connector")" -gt 2 ]; then
            connector_log | tail -n 20 >&2
            exit 1
        fi

        connector_log | grep '^snapshot ' | tail -n 1 || true
        sleep 5
    done
}

require_connector_source() {
    [ -f "$ZIG_CDC_SOURCE/Dockerfile" ] && return 0

    echo "no zig-cdc source at $ZIG_CDC_SOURCE; set ZIG_CDC_SOURCE to its folder" >&2
    exit 1
}

up() {
    require_connector_source

    docker compose build
    docker compose up -d --wait mysql elasticsearch
    load_when_empty "$@"
    create_missing_indices

    docker compose create
    docker compose up -d --wait
    wait_until_streaming

    echo "http://127.0.0.1:8300"
}

stack_test() {
    docker run --rm \
        --network zigcdc-demo_default --network zigcdc-demo_control \
        -v "$PWD/app:/app" -v zigcdc-m2:/root/.m2 -v zigcdc-demo_cdc-state:/state \
        -v "$PWD/elasticsearch:/mappings:ro" \
        -e CDC_STATE_DIR=/state -e DOCKER_URL=http://docker-proxy:2375 \
        -e ELASTICSEARCH_URL=http://elasticsearch:9200 -e MAPPINGS_DIR=/mappings \
        -e MYSQL_HOST=mysql -e STACK_TEST=1 \
        -w /app maven:3.9-eclipse-temurin-25 ./mvnw -B test -Dtest=StackTest
}

case "${1:-up}" in
    down) docker compose down ;;
    reset) docker compose down --volumes ;;
    test) up && stack_test ;;
    up)
        [ $# -eq 0 ] || shift
        up "$@"
        ;;
    *)
        echo "usage: ./run.sh [up [load options] | down | reset | test]" >&2
        exit 2
        ;;
esac
