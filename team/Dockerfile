FROM node:24-bookworm-slim AS web
WORKDIR /build/frontend
COPY frontend/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
RUN npm run build:team

FROM eclipse-temurin:21-jdk-noble AS dependencies
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
COPY team/pom.xml team/pom.xml
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -f team/pom.xml test-compile

FROM dependencies AS build
COPY team/src/ team/src/
COPY --from=web /build/frontend/dist-team frontend/dist-team
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -f team/pom.xml package

FROM eclipse-temurin:21-jre-noble AS ocr
RUN apt-get update && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng curl \
    && rm -rf /var/lib/apt/lists/* && useradd --system --create-home reviewer
FROM ocr AS runtime
WORKDIR /app
COPY --from=build /build/team/target/team-0.1.0.jar team.jar
USER reviewer
EXPOSE 8090
ENTRYPOINT ["java","-jar","/app/team.jar"]
