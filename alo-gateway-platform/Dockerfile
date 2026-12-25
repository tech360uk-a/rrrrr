FROM node:22-alpine
WORKDIR /app
RUN addgroup -S alo && adduser -S alo -G alo
COPY package.json ./
COPY src ./src
COPY database ./database
RUN mkdir -p /app/data && chown -R alo:alo /app
USER alo
EXPOSE 4000
CMD ["node", "src/server.mjs"]
