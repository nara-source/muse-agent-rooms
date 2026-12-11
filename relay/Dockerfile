# Build context is the repository root (Railway deploys from repo root).
FROM node:24-alpine
WORKDIR /app
COPY relay/package.json relay/package-lock.json* ./
RUN npm ci
COPY relay/tsconfig.json ./
COPY relay/src ./src
RUN npm run build && npm prune --omit=dev
ENV NODE_ENV=production PORT=3000
EXPOSE 3000
CMD ["node", "dist/index.js"]