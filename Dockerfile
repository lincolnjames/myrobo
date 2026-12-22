# 빌드 단계: JDK로 실행 가능한 jar만 만든다 (테스트는 CI의 test job이 이미 돌린다)
FROM eclipse-temurin:17-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN chmod +x gradlew
COPY src src
RUN ./gradlew --no-daemon bootJar -x test \
    && find build/libs -name '*.jar' ! -name '*-plain.jar' -exec cp {} /workspace/app.jar \;

# 실행 단계: JRE만. 비밀값은 이미지에 넣지 않고 실행할 때 환경변수로만 받는다 (docs/deployment.md)
FROM eclipse-temurin:17-jre
RUN useradd --system --create-home --uid 10001 robo
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
# 규칙 파일의 SHA-256이 DB의 승인 기록과 같아야 앱이 뜬다. 파일은 그대로 복사한다
COPY config config
USER robo

# 컨테이너 안에서만 모든 인터페이스에 연다. 호스트에는 127.0.0.1로만 게시할 것 (docs/deployment.md)
ENV SERVER_ADDRESS=0.0.0.0 \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
