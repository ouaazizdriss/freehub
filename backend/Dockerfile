# syntax=docker/dockerfile:1.7
# Image de production du backend Spring Modulith de Freelance Hub (API, migrations, purge RGPD).
#   docker build -t freelance-hub-backend backend
# - images de base épinglées par digest (mise à jour : docker buildx imagetools inspect <image>) ;
# - aucun secret dans les couches : toute la configuration arrive par l'environnement à l'exécution ;
# - exécution en utilisateur non root, système de fichiers en lecture seule possible
#   (seuls STORAGE_DIR et /tmp doivent être inscriptibles, cf. docker run --read-only --tmpfs /tmp).
# Une seule image, trois usages (backend/README.md) :
#   API (profil prod par défaut)       docker run … freelance-hub-backend
#   migrations Flyway, puis arrêt      docker run --rm -e DATABASE_USER=<propriétaire du schéma> … freelance-hub-backend --spring.profiles.active=migrate
#   purge RGPD, simulation par défaut  docker run --rm -v <stockage>:/data/storage -e RETENTION_DATABASE_USER=fh_retention … \
#                                        freelance-hub-backend --spring.profiles.active=retention [--apply]
# Les deux commandes remplacent le profil prod (argument de ligne de commande) : elles s'exécutent sans lui.
ARG MAVEN_IMAGE=maven:3.9.14-eclipse-temurin-21-alpine@sha256:6fc501a760cf277ce3702265fc1c88ec8b9fcbb9a264ebd907b65eb18148fbef
ARG JRE_IMAGE=eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70

FROM ${MAVEN_IMAGE} AS build
WORKDIR /build
COPY pom.xml ./
# Dépendances en cache dans une couche séparée : seule la compilation est rejouée quand le code change.
RUN mvn -B -ntp -q dependency:go-offline
COPY src ./src
# Tests exécutés par la CI (job backend, Testcontainers) ; l'image ne fait que construire le jar.
RUN mvn -B -ntp -q package -DskipTests \
    && cp target/freelance-hub-backend-*.jar /build/app.jar

FROM ${JRE_IMAGE} AS runtime
WORKDIR /app
# Utilisateur dédié sans shell ; stockage privé des fichiers (signatures, pièces) sur un volume.
RUN addgroup -S -g 10001 app \
    && adduser -S -D -H -u 10001 -G app -s /sbin/nologin app \
    && mkdir -p /data/storage \
    && chown app:app /data/storage \
    && chmod 0700 /data/storage
# Jar en lecture seule pour l'utilisateur d'exécution.
COPY --from=build --chown=root:root /build/app.jar /app/app.jar
# Toutes les interfaces du conteneur (127.0.0.1 par défaut hors de l'image, application.yml, E8-SEC-15).
ENV SPRING_PROFILES_ACTIVE=prod \
    STORAGE_DIR=/data/storage \
    SERVER_ADDRESS=0.0.0.0
USER app
EXPOSE 8080
VOLUME ["/data/storage"]
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
# Mémoire épuisée : arrêt du processus (redémarré par l'orchestrateur) plutôt qu'une JVM dans un état dégradé (E8-SEC-05).
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
