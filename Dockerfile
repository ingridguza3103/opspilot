
# ==========================================
# Stage 1: Build the React frontend
# ==========================================

FROM node:24-alpine AS frontend-build

WORKDIR /app/frontend

COPY frontend/package.json frontend/package-lock.json ./

RUN npm ci --ignore-scripts

COPY frontend/ ./

RUN npm run build


# ==========================================
# Stage 2: Build the Spring Boot backend
# ==========================================

FROM eclipse-temurin:21-jdk AS backend-build

WORKDIR /app/backend

COPY backend/.mvn/ .mvn/
COPY backend/mvnw backend/pom.xml ./

RUN chmod +x mvnw

RUN ./mvnw --batch-mode dependency:go-offline

COPY backend/src/ src/

COPY --from=frontend-build /app/frontend/dist/ \
    src/main/resources/static/

RUN ./mvnw --batch-mode \
    -Dmaven.test.skip=true \
    package


# ==========================================
# Stage 3: Production runtime
# ==========================================

FROM eclipse-temurin:21-jre-jammy AS runtime

WORKDIR /app

RUN groupadd --system opspilot \
    && useradd --system \
       --gid opspilot \
       --no-create-home opspilot

COPY --from=backend-build \
    --chown=opspilot:opspilot \
    /app/backend/target/*.jar \
    /app/opspilot.jar

ENV PORT=8080

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60.0 -XX:+ExitOnOutOfMemoryError"

USER opspilot

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/opspilot.jar"]
