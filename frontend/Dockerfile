FROM node:22-alpine AS build
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_ENABLE_MEDIA_CAPTURE=false
ARG VITE_ENABLE_TEST_ROUTE=false
ARG VITE_PRODUCT_MODE=PILOT_CORE
ARG VITE_TILE_URL=https://tile.openstreetmap.org/{z}/{x}/{y}.png
ARG VITE_TILE_ATTRIBUTION
ARG VITE_TILE_CSP_SOURCE=https://tile.openstreetmap.org
ENV VITE_ENABLE_MEDIA_CAPTURE=${VITE_ENABLE_MEDIA_CAPTURE}
ENV VITE_ENABLE_TEST_ROUTE=${VITE_ENABLE_TEST_ROUTE}
ENV VITE_PRODUCT_MODE=${VITE_PRODUCT_MODE}
ENV VITE_TILE_URL=${VITE_TILE_URL}
ENV VITE_TILE_ATTRIBUTION=${VITE_TILE_ATTRIBUTION}
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.29-alpine
ARG VITE_TILE_CSP_SOURCE=https://tile.openstreetmap.org
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
RUN sed -i "s|__SNOWOPS_TILE_CSP_SOURCE__|${VITE_TILE_CSP_SOURCE}|g" /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist /usr/share/nginx/html
EXPOSE 8080
