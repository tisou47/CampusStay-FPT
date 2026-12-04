# syntax=docker/dockerfile:1
# Build: docker build -t campusstay-backend ./backend
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --home /app app
WORKDIR /app
COPY --from=build /src/target/campusstay-backend-*.jar app.jar
RUN mkdir -p /app/data/files && chown -R app:app /app
USER app
EXPOSE 8080
# JDK 21: mail code that waits on the network inside `synchronized` holds its carrier thread; with one carrier per vCPU
# one slow SMTP call stopped every request. More carriers than vCPUs keep the others running.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Djdk.virtualThreadScheduler.parallelism=16", "-jar", "/app/app.jar"]
