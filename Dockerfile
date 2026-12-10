# syntax=docker/dockerfile:1.7
# 所有 Java 服务共用一个 Dockerfile，用 MODULE 选择构建哪个模块：
#   docker build --build-arg MODULE=stock-app -t stock-platform/stock-app .
# 三个阶段：Maven 编译打包 → 把 jar 拆成分层目录 → 只带 JRE 的运行镜像。

FROM maven:3.9-eclipse-temurin-17 AS build
ARG MODULE
WORKDIR /src
COPY . .
# Maven 本地仓库用 BuildKit 缓存挂载：第二次构建不用重新下载依赖。-am 同时构建它依赖的 stock-common
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl ${MODULE} -am package -DskipTests \
 && cp ${MODULE}/target/${MODULE}-*.jar /app.jar

FROM eclipse-temurin:17-jre AS layers
WORKDIR /work
COPY --from=build /app.jar app.jar
# 按变化频率分层：依赖（几乎不变）、Spring Boot 启动器、SNAPSHOT 依赖（stock-common）、本服务代码（每次都变）。
# 重新部署时只有最后一层变化，镜像推送 / 拉取只传几百 KB
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:17-jre
# 非 root 运行；时区用 UTC（项目约定：数据库和 JVM 用 UTC，美东时间在代码里用时区 ID 算）
# Sentinel、Nacos 客户端把日志写在 $HOME/logs，XXL-JOB 写在 ./logs：都要给 app 用户可写的目录
# （第一次构建时用 --system 建的用户没有家目录，启动时报 “create Sentinel log base directory error”）
RUN useradd --system --uid 10001 --create-home --home-dir /home/app app \
 && mkdir -p /app/logs && chown app /app/logs
ENV TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
WORKDIR /app
COPY --from=layers /work/extracted/dependencies/ ./
COPY --from=layers /work/extracted/spring-boot-loader/ ./
COPY --from=layers /work/extracted/snapshot-dependencies/ ./
COPY --from=layers /work/extracted/application/ ./
USER app
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
