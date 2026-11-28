FROM eclipse-temurin:21-jdk
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY build/libs/relay-service-1.0.0.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
