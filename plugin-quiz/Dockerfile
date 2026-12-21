FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
LABEL org.opencontainers.image.source="https://github.com/dwspurpleteam/plugins"
WORKDIR /app
COPY --chown=10001:10001 backend/build/libs/plugin-quiz.jar application.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8081
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=6 CMD ["java","-Dloader.main=ru.itmo.plugins.quiz.runtime.HealthProbe","-cp","/app/application.jar","org.springframework.boot.loader.launch.PropertiesLauncher"]
ENTRYPOINT ["java","-jar","/app/application.jar"]
