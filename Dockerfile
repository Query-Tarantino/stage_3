FROM eclipse-temurin:25-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

ARG JAR
WORKDIR /app
COPY ${JAR:?} /app/service.jar

ENTRYPOINT ["java", "-jar", "/app/service.jar"]
