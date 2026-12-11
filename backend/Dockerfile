FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN --mount=type=secret,id=maven_settings --mount=type=secret,id=java_trust \
    if [ -f /run/secrets/maven_settings ] && [ -f /run/secrets/java_trust ]; then \
      mvn -B -ntp -s /run/secrets/maven_settings -Djavax.net.ssl.trustStore=/run/secrets/java_trust -DskipTests package; \
    else mvn -B -ntp -DskipTests package; fi

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build --chmod=644 /app/target/logimind-1.0.0.jar /app/logimind.jar
COPY --chmod=644 src/main/resources/font/DejaVuSans.ttf /usr/share/fonts/truetype/dejavu/DejaVuSans.ttf
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/logimind.jar"]
