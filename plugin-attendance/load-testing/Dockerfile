FROM eclipse-temurin:25-jdk AS jdk
FROM python:3.11-slim
COPY --from=jdk /opt/java/openjdk /opt/java/openjdk
ENV JAVA_HOME=/opt/java/openjdk PATH="/opt/java/openjdk/bin:${PATH}" PYTHONUNBUFFERED=1
WORKDIR /lab
COPY load-testing/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY backend/build/libs/plugin-attendance.jar backend/build/libs/
COPY backend/src/test/proto backend/src/test/proto
COPY load-testing/prepare.py load-testing/Probe.java load-testing/
RUN python load-testing/prepare.py
COPY load-testing/*.py load-testing/
ENTRYPOINT ["python"]
