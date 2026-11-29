# AeroTrack web: build the React app, then serve it with Caddy, which also proxies /api and /ws to the backend
# and gets HTTPS certificates automatically when SITE_ADDRESS is a domain name.

FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY index.html vite.config.js ./
COPY public ./public
COPY src ./src
RUN npx vite build

FROM caddy:2-alpine
COPY Caddyfile /etc/caddy/Caddyfile
COPY caddy/auth-on.caddy caddy/auth-off.caddy /etc/caddy/
COPY --from=build /src/dist /srv
