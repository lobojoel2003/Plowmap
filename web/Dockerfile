# syntax=docker/dockerfile:1.7
# Plowmap web app: SvelteKit (adapter-node) + PostGIS.

FROM node:25-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG BUILD_NUMBER=0
ARG GIT_SHA=unknown
ENV BUILD_NUMBER=${BUILD_NUMBER} GIT_SHA=${GIT_SHA}
RUN npm run build && npm prune --omit=dev --no-audit --no-fund

FROM node:25-alpine
ARG VERSION=dev
ARG GIT_SHA=unknown
LABEL org.opencontainers.image.title="plowmap-web" \
      org.opencontainers.image.description="Snowplow route planner, driver API and public plowed-streets map" \
      org.opencontainers.image.source="https://github.com/lobojoel2003/Plowmap" \
      org.opencontainers.image.licenses="AGPL-3.0-only" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}"
WORKDIR /app
ENV NODE_ENV=production \
    PORT=3000 \
    BODY_SIZE_LIMIT=25M
COPY --from=build --chown=node:node /app/package.json ./
COPY --from=build --chown=node:node /app/node_modules ./node_modules
COPY --from=build --chown=node:node /app/build ./build
USER node
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://127.0.0.1:3000/health >/dev/null || exit 1
CMD ["node", "build"]
