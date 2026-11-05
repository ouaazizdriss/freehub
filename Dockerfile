# syntax=docker/dockerfile:1.7
# Image de production de Freelance Hub (également scannée par Trivy et Hadolint).
# - image de base épinglée par digest (mise à jour : docker buildx imagetools inspect node:24-alpine) ;
# - aucun secret dans les couches : toute la configuration arrive par l'environnement à l'exécution ;
# - exécution en utilisateur non root, système de fichiers en lecture seule possible
#   (seuls STORAGE_DIR et /tmp doivent être inscriptibles, cf. docker run --read-only).
ARG NODE_IMAGE=node:24-alpine@sha256:8a32c8cf649a49915a66e81e7a609223c708d0adabf288ee3f4077d765542f85

FROM ${NODE_IMAGE} AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY package.json package-lock.json ./
COPY prisma ./prisma
COPY prisma.config.ts ./
# URL factice (non secrète) : `prisma generate` et la collecte des pages au build instancient le
# client Prisma sans ouvrir de connexion. La vraie URL est fournie à l'exécution.
ARG BUILD_DATABASE_URL="postgresql://build:build@localhost:5432/build"
# Hôte public, sérialisé dans server.js au build (serverActions.allowedOrigins, cf. next.config.ts).
ARG APP_URL=""
RUN DATABASE_URL="$BUILD_DATABASE_URL" npm ci --no-audit --no-fund
COPY . .
# Sortie standalone : seuls les fichiers tracés sont copiés (SEC-16). Cartes de sources du serveur
# supprimées : non servies, mais elles embarqueraient tout le code source dans l'image (SEC-15).
RUN DATABASE_URL="$BUILD_DATABASE_URL" APP_URL="$APP_URL" npm run build \
    && find .next -name '*.map' -delete

# Image d'exploitation (migrations, purge de rétention) : dépendances complètes, jamais exposée.
#   docker build --target ops -t freelance-hub-ops .
#   docker run --rm -e DATABASE_URL=… freelance-hub-ops                      (prisma migrate deploy)
#   docker run --rm -e DATABASE_URL=… freelance-hub-ops npm run retention     (simulation)
FROM build AS ops
USER node
CMD ["node_modules/.bin/prisma", "migrate", "deploy"]

FROM ${NODE_IMAGE} AS runtime
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    PORT=3000 \
    HOSTNAME=0.0.0.0 \
    STORAGE_DIR=/data/storage
# npm, npx et corepack ne servent qu'au build : retirés de l'image d'exécution (CVE de leurs
# dépendances embarquées, outils exploitables après une compromission — SEC-06).
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack \
           /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
    && mkdir -p /data/storage && chown -R node:node /data
# Code en lecture seule pour l'utilisateur d'exécution ; seul le cache d'images Next est inscriptible.
COPY --from=build --chown=root:root /app/.next/standalone ./
COPY --from=build --chown=root:root /app/.next/static ./.next/static
COPY --from=build --chown=root:root /app/public ./public
RUN mkdir -p .next/cache && chown node:node .next/cache
USER node
EXPOSE 3000
VOLUME ["/data/storage"]
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1:3000/verify || exit 1
CMD ["node", "server.js"]
