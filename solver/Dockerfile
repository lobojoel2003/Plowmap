# syntax=docker/dockerfile:1.7
# Plowmap solver service: FastAPI + OR-Tools + osmnx.

FROM python:3.15-slim AS build
WORKDIR /src
RUN pip install --no-cache-dir build==1.*
COPY pyproject.toml README.md LICENSE ./
COPY src ./src
RUN python -m build --wheel --outdir /dist

FROM python:3.15-slim
ARG VERSION=dev
ARG BUILD_NUMBER=0
ARG GIT_SHA=unknown
LABEL org.opencontainers.image.title="plowmap-solver" \
      org.opencontainers.image.description="Balanced snowplow route optimisation service" \
      org.opencontainers.image.source="https://github.com/lobojoel2003/Plowmap" \
      org.opencontainers.image.licenses="Apache-2.0" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}"
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    PLOWMAP_BUILD_NUMBER=${BUILD_NUMBER}
RUN useradd --create-home --uid 10001 plowmap
COPY --from=build /dist/*.whl /tmp/
RUN set -eux; whl="$(ls /tmp/*.whl)"; pip install --no-cache-dir "${whl}[server,osm]"; rm -f /tmp/*.whl
USER plowmap
WORKDIR /home/plowmap
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=4)"
CMD ["plowmap-solver", "serve", "--host", "0.0.0.0", "--port", "8000", "--workers", "2"]
