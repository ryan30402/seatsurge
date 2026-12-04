# syntax=docker/dockerfile:1

# ---- 1. Build the static bundle ----------------------------------------------
FROM node:22-alpine AS build
WORKDIR /app

# npm ci installs exactly what package-lock.json pins; cached until the lockfile changes.
COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

# ---- 2. Serve it ---------------------------------------------------------------
# The result is plain files. nginx serves them and forwards /api to the backend, so the
# browser only ever talks to one origin.
FROM nginx:1.27-alpine

# Where /api requests go. Overridden per environment (docker compose, Kubernetes).
ENV API_UPSTREAM=backend:8080

# The official image runs envsubst over /etc/nginx/templates/*.template at start-up.
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80
