import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    wavhop_domain: str
    public_broker_url: str
    mosquitto_internal_host: str
    mosquitto_internal_port: int
    mosquitto_admin_user: str
    mosquitto_admin_password: str
    registration_rate_limit: str
    dynsec_timeout_seconds: float

    @classmethod
    def from_env(cls) -> "Settings":
        domain = os.getenv("WAVHOP_DOMAIN", "broker.example.com")
        return cls(
            wavhop_domain=domain,
            public_broker_url=os.getenv("PUBLIC_BROKER_URL", f"mqtts://{domain}:8883"),
            mosquitto_internal_host=os.getenv("MOSQUITTO_INTERNAL_HOST", "mosquitto"),
            mosquitto_internal_port=int(os.getenv("MOSQUITTO_INTERNAL_PORT", "1883")),
            mosquitto_admin_user=os.getenv("MOSQUITTO_ADMIN_USER", "wavhop_dynsec_admin"),
            mosquitto_admin_password=os.getenv("MOSQUITTO_ADMIN_PASSWORD", "test_admin_secret_password"),
            registration_rate_limit=os.getenv("REGISTRATION_RATE_LIMIT", "30/hour"),
            dynsec_timeout_seconds=float(os.getenv("DYNSEC_TIMEOUT_SECONDS", "5.0")),
        )
