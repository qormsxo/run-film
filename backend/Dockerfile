# ---- build ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# 의존성 레이어를 먼저 받아 두면 소스만 바뀔 때 다시 받지 않는다
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon -q > /dev/null

COPY src src
# 테스트는 Testcontainers(Docker)가 필요하므로 이미지 빌드에서는 건너뛰고 로컬/CI에서 돌린다
RUN ./gradlew bootJar -x test --no-daemon

# ---- run ----
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 app \
    && mkdir -p /data/uploads && chown app /data/uploads
COPY --from=build /workspace/build/libs/*.jar app.jar
# /app 은 app 사용자가 쓸 수 없으므로 업로드 폴더를 이미지에서 정해 둔다
ENV RUNFILM_STORAGE_DIR=/data/uploads
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
