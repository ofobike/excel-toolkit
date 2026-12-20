# 后端镜像：直接拷贝宿主机打好的 Spring Boot 3 fat jar（Java 17 编译，可在 JDK 21 运行）
# 先在宿主机执行（JDK 17/21）：cd E:\AI\excel-toolkit && mvn clean package
FROM eclipse-temurin:21-jdk
WORKDIR /app
RUN mkdir -p /app/logs
ENV TZ=Asia/Shanghai
COPY target/excel-toolkit.jar app.jar
EXPOSE 8088
ENTRYPOINT ["java", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=/app/logs/heap.hprof", "-jar", "/app/app.jar"]
