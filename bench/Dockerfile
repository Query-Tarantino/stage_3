FROM eclipse-temurin:25-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends git openssh-client \
    && rm -rf /var/lib/apt/lists/* \
    && git config --system --add safe.directory /repo

COPY bench/target/bench-1.0-SNAPSHOT.jar /app/bench.jar
COPY checks/target/checks-1.0-SNAPSHOT.jar /app/checks.jar
WORKDIR /repo

ENTRYPOINT ["java", "-jar", "/app/bench.jar"]
