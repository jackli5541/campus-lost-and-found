FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 campus \
    && useradd --uid 10001 --gid campus --no-create-home campus \
    && install -d -o campus -g campus /data/media
WORKDIR /app
COPY --from=build /build/target/lost-and-found-0.1.0-SNAPSHOT.jar /app/app.jar
USER campus
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
