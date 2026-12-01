FROM eclipse-mosquitto:2.0

USER root
RUN apk add --no-cache openssl bash

COPY mosquitto.conf /mosquitto/config/mosquitto.conf
COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod +x /usr/local/bin/entrypoint.sh && \
    mkdir -p /mosquitto/certs /mosquitto/data /mosquitto/log && \
    chown -R mosquitto:mosquitto /mosquitto

ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
CMD ["/usr/sbin/mosquitto", "-c", "/mosquitto/config/mosquitto.conf"]
