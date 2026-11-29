# AeroTrack on Render's free plan: the whole app (web server + backend) in ONE container, because a Render web
# service gets a single port. Caddy serves the React app and proxies /api and /ws to the backend on 127.0.0.1:8081,
# exactly as in docker-compose.prod.yml. No database (Render's free PostgreSQL is deleted after 30 days): airports
# are loaded into memory at startup; position history (playback) is off. Build context: the repository root.
# Guide: docs/deploy-render.md.

FROM node:24-alpine AS web
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/index.html frontend/vite.config.js ./
COPY frontend/public ./public
COPY frontend/src ./src
RUN npx vite build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /src
COPY backend/pom.xml .
RUN mvn -B -q dependency:go-offline || true
COPY backend/src ./src
RUN mvn -B -q -DskipTests package && cp target/aerotrack-backend-*.jar /app.jar

FROM caddy:2 AS caddy

FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --home-dir /app app
COPY --from=caddy /usr/bin/caddy /usr/bin/caddy
COPY frontend/Caddyfile /etc/caddy/Caddyfile
COPY frontend/caddy/auth-on.caddy frontend/caddy/auth-off.caddy /etc/caddy/
COPY --from=web /src/dist /srv
COPY --from=backend /app.jar /app/app.jar
COPY deploy/render/start.sh /app/start.sh
RUN chmod 755 /app/start.sh
USER app
WORKDIR /app

# Render sends public traffic to port 10000 and terminates HTTPS itself.
# Memory: the free plan has 512 MB for both processes, so the JVM is kept small (heap 230 MB, C1 compiler only:
# with a fraction of one CPU, C2 compilation would compete with the app for CPU time).
ENV TZ=UTC \
    SITE_ADDRESS=:10000 \
    BACKEND_ADDRESS=127.0.0.1:8081 \
    TRUSTED_PROXIES=private_ranges \
    XDG_DATA_HOME=/tmp/caddy/data \
    XDG_CONFIG_HOME=/tmp/caddy/config \
    SPRING_PROFILES_ACTIVE=prod \
    AEROTRACK_AIRPORTS_INMEMORY=true \
    JAVA_TOOL_OPTIONS="-Xmx230m -Xss512k -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=32m -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Duser.timezone=UTC"
EXPOSE 10000
ENTRYPOINT ["/app/start.sh"]
