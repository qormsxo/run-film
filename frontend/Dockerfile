# ---- build ----
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

# ---- serve ----
FROM nginx:1.29-alpine
# 업로드 상한 기본값 (배포 compose에서 100m로 덮어쓴다)
ENV CLIENT_MAX_BODY_SIZE=250m
# 사이트 주소 기본값 (compose에서 PUBLIC_BASE_URL로 덮어쓴다)
ENV SITE_URL=http://localhost:3000
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY proxy-headers.inc /etc/nginx/conf.d/proxy-headers.inc
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
