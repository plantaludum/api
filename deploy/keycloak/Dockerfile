# syntax=docker/dockerfile:1

# Keycloak for production: the version of the local stack, with the Plantaludum pages and a
# configuration built ahead of time. See docs/deployment/architecture.md.
#
#   docker build --secret id=github_token,env=GITHUB_TOKEN deploy/keycloak

ARG KEYCLOAK_VERSION=26.0.1

FROM node:24-bookworm AS theme
# The theme is built from its public repository at this commit. To deliver new pages, change
# the commit here and publish the image again.
ARG THEME_REPOSITORY=https://github.com/plantaludum/keycloak-theme.git
ARG THEME_COMMIT=026ba16c84322919048f3f95b547f67d219894a6
# The Keycloakify build packages the theme with Maven.
RUN apt-get update \
    && apt-get install -y --no-install-recommends maven \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /theme
RUN git init --quiet . \
    && git remote add origin "$THEME_REPOSITORY" \
    && git fetch --quiet --depth 1 origin "$THEME_COMMIT" \
    && git checkout --quiet FETCH_HEAD
# The theme takes its components from GitHub Packages, which asks for a token even for a public
# package. The token is a secret mount, so it is in no layer and not in the build history. Only
# the installation receives it: the build of the theme runs without it.
RUN --mount=type=secret,id=github_token,env=GITHUB_PACKAGES_TOKEN,required=true npm ci
RUN npm run build-keycloak-theme

FROM quay.io/keycloak/keycloak:${KEYCLOAK_VERSION} AS builder
# Build options: `kc.sh build` records them, and `start --optimized` does not read them again.
ENV KC_DB=postgres \
    KC_HEALTH_ENABLED=true \
    KC_METRICS_ENABLED=true
# The file for Keycloak 26, under the name docs/keycloak-realm.md gives to an installed theme.
COPY --from=theme /theme/dist_keycloak/keycloak-theme-for-kc-all-other-versions.jar /opt/keycloak/providers/keycloak-plantaludum-theme.jar
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:${KEYCLOAK_VERSION}
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ARG THEME_COMMIT=026ba16c84322919048f3f95b547f67d219894a6
LABEL org.opencontainers.image.title="Plantaludum Keycloak" \
      org.opencontainers.image.source="https://github.com/plantaludum/api" \
      org.plantaludum.keycloak-theme.revision="${THEME_COMMIT}"
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
# The import creates the realm only when it does not exist: an existing realm keeps its settings.
CMD ["start", "--optimized", "--import-realm"]
