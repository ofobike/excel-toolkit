# 后端镜像：直接拷贝宿主机打好的 fat jar
# 先在宿主机执行（JDK21）：cd E:\AI\excel-toolkit && mvn -DskipTests package
FROM eclipse-temurin:21-jdk
WORKDIR /app
RUN mkdir -p /app/logs
ENV TZ=Asia/Shanghai
COPY target/excel-toolkit.jar app.jar
EXPOSE 8088
ENTRYPOINT ["java", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=/app/logs/heap.hprof", "-jar", "/app/app.jar"]
