FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /src
COPY pom.xml ./
COPY wire-service/pom.xml wire-service/pom.xml
COPY qa-automation/pom.xml qa-automation/pom.xml
# This layer holds every dependency and changes only with a pom.xml. The empty build adds what go-offline leaves out,
# and the real build below stays offline to prove that nothing is missing.
RUN mvn -B -ntp -pl wire-service -am org.apache.maven.plugins:maven-dependency-plugin:go-offline \
        package -DskipTests -Dspring-boot.repackage.skip
COPY wire-service/src wire-service/src
RUN mvn -B -o -pl wire-service -am -DskipTests package

FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
WORKDIR /app
COPY --from=build /src/wire-service/target/wire-service.jar app.jar
ARG REVISION=unknown
ENV WIRECHECK_REVISION=$REVISION
LABEL org.opencontainers.image.revision=$REVISION
RUN install -d -o 10001 -g 10001 /data/settlement
ENV WIRECHECK_SETTLEMENT_DIRECTORY=/data/settlement
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
