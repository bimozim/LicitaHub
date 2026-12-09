# syntax=docker/dockerfile:1.7
FROM node:22.23.5-bookworm-slim AS build
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY . .
RUN npm run build -- --configuration production

FROM nginx/nginx-unprivileged:1.30.8-alpine3.24 AS runtime
USER 0
RUN apk upgrade --no-cache \
    && rm -f /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist/frontend/browser/ /usr/share/nginx/html/
COPY deploy/nginx/50x.html /usr/share/nginx/html/50x.html
COPY deploy/nginx/nginx.conf /etc/nginx/nginx.conf
COPY deploy/nginx/site.conf.template /etc/nginx/templates/default.conf.template
USER 101
EXPOSE 8080 8443
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -q --spider http://127.0.0.1:8080/ || exit 1
