FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -P no-checks -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=models bge-small-en-v1.5 models/bge-small-en-v1.5
COPY --from=build /app/target/directory.jar .
ENV EMBEDDING_MODEL_DIR=/app/models/bge-small-en-v1.5
ENV MAPPINGS_DIR=/mappings
RUN mkdir /state && chown 1000:1000 /state
USER 1000
EXPOSE 8300
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "directory.jar"]
