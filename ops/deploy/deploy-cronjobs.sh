#!/usr/bin/bash
set -e -o pipefail

export $(grep -E '^(IMAGE_REPO)' ../../.env)

envsubst '${IMAGE_REPO}' < production/jobs/locale-summary-refresh-cronjob.yml | kubectl apply -f -
envsubst '${IMAGE_REPO}' < production/jobs/city-query-warmup-cronjob.yml | kubectl apply -f -
