FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app

COPY .mvn/settings-mirror.xml /root/.m2/settings.xml
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B clean package -DskipTests \
      -Daether.connector.basic.threads=4 \
      -Daether.connector.http.retryHandler.count=6 \
      -Daether.connector.http.retryHandler.interval=5000

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S tulpar && adduser -S tulpar -G tulpar
USER tulpar:tulpar
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
