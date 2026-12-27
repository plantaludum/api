# Image of the backup job: the PostgreSQL 17 client, restic and the scripts of this folder.
# See docs/deployment/backups.md.
FROM postgres:17-alpine
RUN apk add --no-cache restic openssh-client-default
COPY --chmod=755 backup.sh restore.sh /usr/local/bin/
# The entrypoint of the PostgreSQL image would start a server.
ENTRYPOINT []
CMD ["backup.sh"]
