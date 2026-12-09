# Official multi-architecture RabbitMQ image, pinned to its OCI index digest.
FROM rabbitmq:4.4.1-alpine@sha256:c71e1fed771e837b535e8dc6f54f09b6048190b71e85003d02afc07e6542f0df

USER root
RUN apk add --no-cache --upgrade \
    busybox=1.37.0-r32 \
    busybox-binsh=1.37.0-r32 \
    libcrypto3=3.5.10-r0 \
    libssl3=3.5.10-r0 \
    zlib=1.4-r0

USER rabbitmq
