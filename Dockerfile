# MealFlowBackend on a container host. Two stages so the runtime image carries no Maven or source.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/mealflow-backend-0.1.0-SNAPSHOT.jar app.jar
# Render sets PORT; the app reads SERVER_PORT.
ENV SERVER_PORT=8080
EXPOSE 8080
ENTRYPOINT ["sh","-c","java -Xmx512m -jar app.jar"]
