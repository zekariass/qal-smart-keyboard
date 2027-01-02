# syntax=docker/dockerfile:1
# Zekey admin console image (infra/deploy). Built by .github/workflows/release.yml, or on the VPS with `deploy.sh --build`.
# The two NEXT_PUBLIC_* values are public (they end up in the browser) and are fixed when the image is built: a new
# API address or Google client id needs a new image. No secrets go in here.

FROM node:24-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund

FROM node:24-alpine AS build
WORKDIR /app
ARG NEXT_PUBLIC_ZEKEY_API_BASE_URL=""
ARG NEXT_PUBLIC_GOOGLE_CLIENT_ID=""
ENV NEXT_PUBLIC_ZEKEY_API_BASE_URL=$NEXT_PUBLIC_ZEKEY_API_BASE_URL \
    NEXT_PUBLIC_GOOGLE_CLIENT_ID=$NEXT_PUBLIC_GOOGLE_CLIENT_ID \
    ADMIN_WEB_STANDALONE=1 \
    NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
# Without the API address the console would call http://localhost:8081 (the dev default) from every browser.
RUN test -n "$NEXT_PUBLIC_ZEKEY_API_BASE_URL" \
      || { echo "build arg NEXT_PUBLIC_ZEKEY_API_BASE_URL is required, e.g. https://api.example.com" >&2; exit 1; } \
 && npm run build

FROM node:24-alpine
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    PORT=3000 \
    HOSTNAME=0.0.0.0
COPY --from=build --chown=node:node /app/.next/standalone ./
COPY --from=build --chown=node:node /app/.next/static ./.next/static
COPY --from=build --chown=node:node /app/public ./public
USER node
EXPOSE 3000
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
  CMD ["node", "-e", "fetch('http://127.0.0.1:3000/').then(r=>process.exit(r.status<500?0:1)).catch(()=>process.exit(1))"]
CMD ["node", "server.js"]
