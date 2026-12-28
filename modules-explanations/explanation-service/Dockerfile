# The explanation service as an image: the module's jar, its libraries, and a copy of the lexicon of this image's own. Its
# context is prepared by image.sh: nothing is compiled or fetched here. A catalogue's jars, its builders and its plans, are
# mounted at /app/catalogue.
# JAVA: the least long-term release that every library is content with (image.sh reads it in them).
ARG JAVA
FROM eclipse-temurin:${JAVA}-jre
COPY lib /app/lib
COPY lexicon /app/lexicon
ARG COMMIT=unknown
ENV EXPLAINER_COMMIT=$COMMIT EXPLAINER_LEXICON=/app/lexicon EXPLAINER_LISTEN=0.0.0.0:7094
EXPOSE 7094
USER 65534:65534
# with bash alone: not every release of the base image has curl
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/7094 && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && head -1 <&3 | grep -q ' 200'"]
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-cp", "/app/lib/*:/app/catalogue/*", "org.openprovenance.prov.explanation.service.Service"]
