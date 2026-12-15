# Cloud Run 用のイメージ。先に ./mvnw package で target/app.jar を作ってからビルドする
# （GitHub Actions の .github/workflows/mayu-ams-web-deploy.yml が行う）
FROM eclipse-temurin:21-jre

# root で動かさない
RUN useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --chown=app:app target/app.jar app.jar
USER app

# Cloud Run の /tmp（CSV の一時ファイル）はメモリーを使うので、ヒープはメモリーの 6 割までにする
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
# Cloud Run は環境変数 PORT（既定 8080）で待ち受けるよう求める
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
