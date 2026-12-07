FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /source
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "service.jar"]

FROM runtime AS verified
COPY --chmod=0644 target/mini-wsa-1.0.0.jar service.jar

FROM runtime AS from-source
COPY --from=build --chmod=0644 /source/target/mini-wsa-1.0.0.jar service.jar
