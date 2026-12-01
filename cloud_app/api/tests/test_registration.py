import re
from fastapi.testclient import TestClient
from .conftest import FakeDynSecClient


def test_health_endpoint_reports_ok(client: TestClient, fake_dynsec: FakeDynSecClient) -> None:
    resp = client.get("/health")
    assert resp.status_code == 200
    body = resp.json()
    assert body == {"status": "ok", "broker_reachable": True}

    fake_dynsec.broker_online = False
    resp_degraded = client.get("/health")
    assert resp_degraded.status_code == 200
    assert resp_degraded.json() == {"status": "degraded", "broker_reachable": False}


def test_register_new_device_generates_high_entropy_credentials_and_never_touches_aes_key(
    client: TestClient,
    fake_dynsec: FakeDynSecClient,
) -> None:
    resp = client.post(
        "/api/v1/devices/register",
        json={"device_name": "Maarij's Laptop"},
        headers={"X-Forwarded-For": "203.0.113.10"},
    )
    assert resp.status_code == 201
    data = resp.json()

    assert data["v"] == 1
    assert data["broker"] == "mqtts://broker.example.com:8883"
    assert data["device_name"] == "Maarij's Laptop"
    assert re.match(r"^usr_[a-f0-9]{12}$", data["user_id"])
    assert re.match(r"^dev_[a-f0-9]{12}$", data["device_id"])

    # Phone credentials (placed into v1 QR code schema)
    assert data["username"] == f"mqtt_{data['device_id']}"
    assert len(data["password"]) == 32
    assert data["password"].isalnum()

    # Dedicated PC credentials
    assert data["pc_username"] == f"mqtt_pc_{data['device_id']}"
    assert len(data["pc_password"]) == 32
    assert data["pc_password"].isalnum()
    assert data["pc_password"] != data["password"]

    # Strict Invariant: cloud_app NEVER generates or returns aes_key
    assert "aes_key" not in data
    assert len(fake_dynsec.executed_batches) == 1


def test_register_second_pc_with_existing_user_id_shares_user_namespace(
    client: TestClient,
) -> None:
    first = client.post(
        "/api/v1/devices/register",
        json={"device_name": "Work Laptop"},
        headers={"X-Forwarded-For": "203.0.113.20"},
    ).json()

    second_resp = client.post(
        "/api/v1/devices/register",
        json={"device_name": "Gaming Rig", "existing_user_id": first["user_id"]},
        headers={"X-Forwarded-For": "203.0.113.20"},
    )
    assert second_resp.status_code == 201
    second = second_resp.json()

    assert second["user_id"] == first["user_id"]
    assert second["device_id"] != first["device_id"]
    assert second["state_topic"] == f"media/users/{first['user_id']}/devices/{second['device_id']}/state"


def test_register_rejects_aes_key_or_extra_fields_in_request(client: TestClient) -> None:
    resp = client.post(
        "/api/v1/devices/register",
        json={
            "device_name": "Maarij's Laptop",
            "aes_key": "dGhpcy1zaG91bGQtbmV2ZXItYmUtc2VudC10by1jbG91ZA==",
        },
        headers={"X-Forwarded-For": "203.0.113.30"},
    )
    assert resp.status_code == 422


def test_register_rate_limiting_enforced_per_ip(client: TestClient) -> None:
    headers = {"X-Forwarded-For": "198.51.100.77"}
    # Test fixture configures 5/hour rate limit
    for i in range(5):
        r = client.post(
            "/api/v1/devices/register",
            json={"device_name": f"PC #{i + 1}"},
            headers=headers,
        )
        assert r.status_code == 201

    blocked = client.post(
        "/api/v1/devices/register",
        json={"device_name": "PC #6 Abuse Attempt"},
        headers=headers,
    )
    assert blocked.status_code == 429
