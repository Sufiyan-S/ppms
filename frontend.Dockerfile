# The build stage runs on the build machine's own CPU; its output is plain HTML/JS for any server.
FROM --platform=$BUILDPLATFORM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# Compressed once here, so nginx serves the .gz files (gzip_static) instead of compressing on every request.
RUN npm run build \
    && find dist -type f \( -name '*.js' -o -name '*.css' -o -name '*.svg' -o -name '*.html' \) -exec gzip -k -9 {} +

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
