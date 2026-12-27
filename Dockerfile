# syntax=docker/dockerfile:1

# Image of the API: the server, the avatar generator and the maintenance commands
# (seed, ingest, enrich, migrate). See docs/deployment/architecture.md.
#
#   docker build --secret id=github_token,env=GITHUB_TOKEN \
#     --build-arg VERSION=$(git rev-parse --short HEAD) --build-arg COMMIT=$(git rev-parse HEAD) .

# The runtime stage must have a glibc at least as recent as this stage (bookworm 2.36, noble 2.39).
FROM rust:1.88-bookworm AS avatar-generator
WORKDIR /src/avatar-generator
COPY avatar-generator/ ./
RUN --mount=type=cache,target=/usr/local/cargo/registry \
    cargo build --release --locked

FROM maven:3.9-eclipse-temurin-21 AS server
WORKDIR /src
# GitHub Packages asks for a token even for a public package. The settings name the variable
# only: the value comes from the secret mount of the RUN below.
COPY <<'SETTINGS' /root/.m2/settings.xml
<settings>
  <servers>
    <server>
      <id>github-plantaludum</id>
      <username>plantaludum</username>
      <password>${env.GITHUB_TOKEN}</password>
    </server>
  </servers>
</settings>
SETTINGS
COPY . .
# The token is a secret mount, so it is in no layer and not in the build history. The tests do
# not run here: the continuous integration runs them on the same commit.
RUN --mount=type=secret,id=github_token,env=GITHUB_TOKEN,required=true \
    --mount=type=cache,target=/root/.m2/repository \
    mvn -B -pl server -am package -DskipTests \
    && cp "$(ls server/target/server-*.jar | grep -v -- '-sources' | head -n1)" /server.jar

FROM eclipse-temurin:21-jre-noble
RUN groupadd --system --gid 10001 plantaludum \
    && useradd --system --uid 10001 --gid plantaludum --home-dir /app --no-create-home plantaludum
WORKDIR /app
COPY --from=avatar-generator /src/avatar-generator/target/release/plantaludum-avatar /app/plantaludum-avatar
COPY --from=server /server.jar /app/server.jar
COPY --chmod=755 deploy/api/entrypoint.sh /app/entrypoint.sh

ARG VERSION=unknown
ARG COMMIT=unknown
ENV AVATAR_GENERATOR_PATH=/app/plantaludum-avatar \
    PLANTALUDUM_BUILD_VERSION=${VERSION} \
    PLANTALUDUM_BUILD_COMMIT=${COMMIT}
LABEL org.opencontainers.image.title="Plantaludum API" \
      org.opencontainers.image.source="https://github.com/plantaludum/api" \
      org.opencontainers.image.licenses="AGPL-3.0-only" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${COMMIT}"

USER plantaludum
EXPOSE 8080
ENTRYPOINT ["/app/entrypoint.sh"]
