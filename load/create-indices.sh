#!/bin/sh
set -eu

: "${ELASTICSEARCH_URL:?set it to the address of Elasticsearch}"
: "${ELASTICSEARCH_API_KEY:?set it to an API key that may create the indices}"

mappings="$(dirname "$0")/../elasticsearch"
newline='
'

ask() {
    printf 'Authorization: ApiKey %s\n' "$ELASTICSEARCH_API_KEY" |
        curl -sS --connect-timeout 5 --max-time 90 --retry 5 -H @- -w '\n%{http_code}' "$@"
}

status_of() {
    printf '%s' "${1##*"$newline"}"
}

delete() {
    answer="$(ask -X DELETE "${ELASTICSEARCH_URL%/}/$1?ignore_unavailable=true")"
    if [ "$(status_of "$answer")" != 200 ]; then
        echo "DELETE /$1 failed: $answer" >&2
        exit 1
    fi

    echo "$1 deleted"
}

for index in categories links; do
    if [ "${1:-}" = --replace ]; then
        delete "$index"
    fi

    found="$(ask -I "${ELASTICSEARCH_URL%/}/$index")" || true
    if [ "$(status_of "$found")" = 200 ]; then
        echo "$index is there"
        continue
    fi

    mapping="$(sed 's/, "refresh_interval": "-1"//' "$mappings/$index.json")"
    answer="$(ask -X PUT -H 'content-type: application/json' --data-binary "$mapping" "${ELASTICSEARCH_URL%/}/$index")"
    if [ "$(status_of "$answer")" != 200 ]; then
        echo "PUT /$index failed: $answer" >&2
        exit 1
    fi

    echo "$index created"
done
