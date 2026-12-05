# ==============================================================================
# GoldForge API - Dockerfile Multi-Stage (Build no CI/Docker + Runtime Alpine)
# ==============================================================================

# Estágio 1: Compilação do artefato (.jar) via Maven Wrapper + JDK 21
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /build

# Copia primeiro os arquivos de definição de dependências para aproveitar o cache de camadas
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B

# Copia o código-fonte e empacota o executável Spring Boot
COPY src/ src/
RUN ./mvnw clean package -DskipTests -B

# Estágio 2: Runtime leve e seguro com JRE 21 Alpine e usuário sem privilégios
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

# Criação de usuário e grupo não-root (Princípio do Menor Privilégio)
RUN addgroup -S appgroup && adduser -S appuser -G appgroup

# Copia apenas o .jar compilado do estágio builder
COPY --from=builder --chown=appuser:appgroup /build/target/*.jar app.jar

USER appuser

EXPOSE 8080

# JVM configurada para respeitar o mem_limit do container com folga off-heap para Argon2id
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=60.0 -Duser.timezone=America/Sao_Paulo -Djava.security.egd=file:/dev/./urandom"

# exec garante que a JVM seja PID 1 e receba SIGTERM para Graceful Shutdown limpo
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
