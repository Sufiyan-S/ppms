# Splitting the jar into layers and listing the JDK modules it uses runs on the build machine's own CPU;
# the output is the same for any server.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk-alpine AS layers

ARG APP_JAR

WORKDIR /build
COPY ${APP_JAR} app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted \
    && jdeps --ignore-missing-deps --print-module-deps --multi-release 21 --recursive \
        --class-path 'extracted/dependencies/BOOT-INF/lib/*' \
        extracted/application/BOOT-INF/classes > jdeps-modules.txt \
    && cat jdeps-modules.txt

# jlink must run on the server's CPU type: it copies that platform's JDK modules into the runtime.
FROM eclipse-temurin:21-jdk-alpine AS runtime

COPY --from=layers /build/jdeps-modules.txt /tmp/jdeps-modules.txt
# jdeps cannot see modules loaded by reflection or ServiceLoader, so these are added by hand:
#   java.naming, java.sql, java.management, jdk.management - JNDI lookups, JDBC, Hikari/actuator JMX beans
#   jdk.crypto.ec                                          - EC keys and ECDHE suites for TLS to SMTP and Postgres (still its own module on 21)
#   java.security.jgss, java.security.sasl                 - GSSAPI/SASL login options in the Postgres driver and Jakarta Mail
#   jdk.unsupported, java.instrument                        - sun.misc.Unsafe and ByteBuddy used by Hibernate and Caffeine
#   jdk.zipfs, jdk.charsets                                 - zip file systems and non-UTF-8 charsets in imported files
#   jdk.localedata                                          - number and date formats for locales other than English
#   java.net.http                                           - the JDK HTTP client
RUN jlink \
        --add-modules "$(cat /tmp/jdeps-modules.txt),java.naming,java.sql,java.management,jdk.management,java.security.jgss,java.security.sasl,jdk.crypto.ec,jdk.unsupported,java.instrument,jdk.zipfs,jdk.charsets,jdk.localedata,java.net.http" \
        --strip-debug --no-man-pages --no-header-files --compress=zip-6 \
        --output /javaruntime

# Same Alpine release as the eclipse-temurin:21-jdk-alpine stage above, so the runtime links against the same musl.
FROM alpine:3.24

ENV JAVA_HOME=/opt/java \
    PATH=/opt/java/bin:$PATH \
    LANG=C.UTF-8

COPY --from=runtime /javaruntime /opt/java

# UID 1000 matches the host "ubuntu" user that owns the mounted log directory.
RUN addgroup -S -g 1000 app && adduser -S -u 1000 -G app -H app

WORKDIR /app

# Least-changing layer first, so a code-only change re-sends just the small application layer.
COPY --from=layers /build/extracted/dependencies/ ./
COPY --from=layers /build/extracted/spring-boot-loader/ ./
COPY --from=layers /build/extracted/snapshot-dependencies/ ./
COPY --from=layers /build/extracted/application/ ./
RUN mkdir -p /app/logs && chown -R app:app /app/logs

USER app

# The heap follows the container memory limit; set JAVA_TOOL_OPTIONS in .env to replace these.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:MaxMetaspaceSize=160m -XX:+ExitOnOutOfMemoryError"

EXPOSE 8080

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
