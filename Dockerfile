FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /source
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp verify

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN mkdir data && chown 10001:10001 data
COPY --from=build /source/target/mini-wsa-1.0.0.jar service.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "service.jar"]
