FROM node:22-alpine
WORKDIR /app
COPY relay/package.json relay/package-lock.json relay/
RUN cd relay && npm ci --omit=dev
COPY relay/server.mjs relay/
COPY web web
USER node
ENV PORT=8787 TRUST_PROXY=1
EXPOSE 8787
CMD ["node", "relay/server.mjs"]
