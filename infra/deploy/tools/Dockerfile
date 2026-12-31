# syntax=docker/dockerfile:1
# Zekey ops tools image: age (backup encryption) and the AWS CLI (upload to Cloudflare R2 or any S3-compatible bucket).
# Used by backup.sh / restore.sh so the VPS, which also hosts another app, needs nothing installed besides Docker.
# pg_dump / pg_restore run inside the postgres container instead, so their version always matches the server.
FROM alpine:3.23
RUN apk add --no-cache age aws-cli bash \
 && adduser -D -u 10002 tools
USER tools
WORKDIR /work
