FROM node:22-alpine AS builder
WORKDIR /workspace

COPY server/package*.json ./server/
RUN cd server && npm ci

COPY server/tsconfig.json ./server/tsconfig.json
COPY server/src ./server/src
COPY src/services/modLookup/core ./src/services/modLookup/core

RUN cd server && npm run build

FROM node:22-alpine AS runtime
WORKDIR /app
ENV NODE_ENV=production
ENV PORT=8787
ENV HOST=0.0.0.0

COPY server/package*.json ./
RUN npm ci --omit=dev

COPY --from=builder /workspace/server/dist ./dist

EXPOSE 8787
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT:-8787}/healthz || exit 1

CMD ["node", "dist/server/src/index.js"]
