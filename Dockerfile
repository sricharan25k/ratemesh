# ---- Build stage ----
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /app

# Copy Maven wrapper and pom first — layer caching means dependencies
# are only re-downloaded when pom.xml changes, not on every code change.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw dependency:go-offline -B

# Copy source and build
COPY src ./src
RUN ./mvnw package -DskipTests -B

# ---- Runtime stage ----
FROM eclipse-temurin:21-jre-alpine AS runtime

WORKDIR /app

# Non-root user — never run JVM applications as root in a container.
RUN addgroup -S ratemesh && adduser -S ratemesh -G ratemesh

# Copy the fat jar from the build stage.
COPY --from=builder /app/target/*.jar app.jar

RUN chown ratemesh:ratemesh app.jar

USER ratemesh

EXPOSE 8080

# JVM flags:
#   -XX:+UseContainerSupport        honour cgroup CPU/memory limits
#   -XX:MaxRAMPercentage=75.0       use 75% of container memory for heap
#   -XX:+ExitOnOutOfMemoryError     crash fast instead of limping along
#   -Djava.security.egd=...         faster startup — avoids blocking /dev/random
ENTRYPOINT ["java","-XX:+UseContainerSupport","-XX:MaxRAMPercentage=75.0","-XX:+ExitOnOutOfMemoryError","-Djava.security.egd=file:/dev/./urandom","-jar","app.jar"]

