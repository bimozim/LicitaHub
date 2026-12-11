FROM clamav/clamav:1.5.5@sha256:cc5dfc094ba3afcec914ce00a860e9263d24ac6625131fc69c943cdd2bae5f56

USER root
RUN apk add --no-cache --upgrade \
      busybox=1.37.0-r32 \
      busybox-binsh=1.37.0-r32 \
      libcrypto3=3.5.10-r0 \
      libssl3=3.5.10-r0 \
      ssl_client=1.37.0-r32 \
    && install -d -o clamav -g clamav /run/clamav \
    && chown -R clamav:clamav /var/lib/clamav /var/log/clamav

COPY --chown=clamav:clamav deploy/images/clamav-entrypoint.sh /usr/local/bin/clamav-entrypoint
RUN chmod 0555 /usr/local/bin/clamav-entrypoint

USER clamav
ENTRYPOINT ["/sbin/tini", "--", "/usr/local/bin/clamav-entrypoint"]
