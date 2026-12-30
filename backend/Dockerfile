# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
ARG APP_VERSION=dev
ENV APP_VERSION=$APP_VERSION
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
