#!/bin/sh
set -eu

: "${ELASTICSEARCH_URL:?set it to the address of Elasticsearch}"
: "${ELASTICSEARCH_API_KEY:?set it to an API key that may create the indices}"

mappings="$(dirname "$0")/../elasticsearch"
newline='
'

ask() {
    printf 'Authorization: ApiKey %s\n' "$ELASTICSEARCH_API_KEY" |
        curl -sS --connect-timeout 5 --max-time 90 -H @- -w '\n%{http_code}' "$@"
}

status_of() {
    printf '%s' "${1##*"$newline"}"
}

for index in categories links; do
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
