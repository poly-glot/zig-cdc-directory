FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -P no-checks -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/directory.jar .
RUN mkdir /state && chown 1000:1000 /state
USER 1000
EXPOSE 8300
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "directory.jar"]
