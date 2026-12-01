from typing import List
import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.dynsec_client import (
    MosquittoDynSecClient,
    MosquittoDynSecPolicySimulator,
)
from app.main import create_app


class FakeDynSecClient(MosquittoDynSecClient):
    """
    Test double for MosquittoDynSecClient that intercepts `$CONTROL/dynamic-security/v1`
    command batches and applies them directly to an in-memory MosquittoDynSecPolicySimulator.
    """

    def __init__(self, settings: Settings) -> None:
        super().__init__(settings)
        self.simulator = MosquittoDynSecPolicySimulator()
        self.executed_batches: List[list] = []
        self.broker_online = True

    def check_broker_reachable(self) -> bool:
        return self.broker_online

    def _execute_dynsec_commands(self, commands: list) -> None:
        self.executed_batches.append(commands)
        self.simulator.apply_commands(commands)


@pytest.fixture()
def test_settings() -> Settings:
    return Settings(
        wavhop_domain="broker.example.com",
        public_broker_url="mqtts://broker.example.com:8883",
        mosquitto_internal_host="127.0.0.1",
        mosquitto_internal_port=1883,
        mosquitto_admin_user="wavhop_dynsec_admin",
        mosquitto_admin_password="super_secret_admin_password_123456",
        registration_rate_limit="5/hour",
        dynsec_timeout_seconds=2.0,
    )


@pytest.fixture()
def fake_dynsec(test_settings: Settings) -> FakeDynSecClient:
    return FakeDynSecClient(test_settings)


@pytest.fixture()
def client(test_settings: Settings, fake_dynsec: FakeDynSecClient) -> TestClient:
    app = create_app(settings=test_settings, dynsec_client=fake_dynsec)
    return TestClient(app)
