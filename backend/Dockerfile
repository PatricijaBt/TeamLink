# Builds one module (api or socket-service) into a runnable image.
FROM eclipse-temurin:21-jdk AS build
ARG MODULE=api
WORKDIR /src
COPY . .
RUN ./gradlew :${MODULE}:bootJar --no-daemon -x test

FROM eclipse-temurin:21-jre
ARG MODULE=api
WORKDIR /app
COPY --from=build /src/${MODULE}/build/libs/*.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
