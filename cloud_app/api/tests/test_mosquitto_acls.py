from fastapi.testclient import TestClient
from .conftest import FakeDynSecClient


def test_strict_user_isolation_and_role_direction_acls(
    client: TestClient,
    fake_dynsec: FakeDynSecClient,
) -> None:
    """
    Verifies strict Mosquitto Dynamic Security ACL isolation:
    1. User A's PC can ONLY publish to its own `state` topic and subscribe to its own `control` topic.
    2. User A's Phone can ONLY subscribe to `media/users/{user_a}/devices/+/state` and publish to
       `media/users/{user_a}/devices/{device_id}/control`.
    3. Neither User A's PC nor User A's Phone can publish or subscribe to any of User B's topics.
    4. Wildcard escalation (`media/users/+/devices/+/state` or `#`) is strictly denied.
    """
    user_a_pc1 = client.post(
        "/api/v1/devices/register",
        json={"device_name": "User A Laptop 1"},
        headers={"X-Forwarded-For": "192.0.2.10"},
    ).json()

    user_a_pc2 = client.post(
        "/api/v1/devices/register",
        json={"device_name": "User A Desktop 2", "existing_user_id": user_a_pc1["user_id"]},
        headers={"X-Forwarded-For": "192.0.2.10"},
    ).json()

    user_b_pc1 = client.post(
        "/api/v1/devices/register",
        json={"device_name": "User B Laptop"},
        headers={"X-Forwarded-For": "192.0.2.20"},
    ).json()

    sim = fake_dynsec.simulator

    uid_a = user_a_pc1["user_id"]
    dev_a1 = user_a_pc1["device_id"]
    dev_a2 = user_a_pc2["device_id"]
    pc_a1_user = user_a_pc1["pc_username"]
    phone_a_user = user_a_pc1["username"]

    uid_b = user_b_pc1["user_id"]
    dev_b1 = user_b_pc1["device_id"]
    pc_b1_user = user_b_pc1["pc_username"]
    phone_b_user = user_b_pc1["username"]

    # 1. Credential verification
    assert sim.authenticate(pc_a1_user, user_a_pc1["pc_password"]) is True
    assert sim.authenticate(pc_a1_user, "wrong_password") is False
    assert sim.authenticate(phone_a_user, user_a_pc1["password"]) is True

    # 2. User A PC #1 Least-Privilege ACL checks
    assert sim.can_publish(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a1}/state") is True
    assert sim.can_subscribe(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a1}/control") is True
    assert sim.can_receive(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a1}/control") is True

    # PC #1 MUST NOT publish to its own control topic or subscribe to state
    assert sim.can_publish(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a1}/control") is False
    assert sim.can_subscribe(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a1}/state") is False
    # PC #1 MUST NOT publish to User A's second PC (PC #2) state topic
    assert sim.can_publish(pc_a1_user, f"media/users/{uid_a}/devices/{dev_a2}/state") is False
    # PC #1 MUST NOT access User B's topics
    assert sim.can_publish(pc_a1_user, f"media/users/{uid_b}/devices/{dev_b1}/state") is False
    assert sim.can_subscribe(pc_a1_user, f"media/users/{uid_b}/devices/{dev_b1}/control") is False

    # 3. User A Phone Least-Privilege ACL checks (Multi-PC wildcard support within User A)
    assert sim.can_subscribe(phone_a_user, f"media/users/{uid_a}/devices/+/state") is True
    assert sim.can_receive(phone_a_user, f"media/users/{uid_a}/devices/{dev_a1}/state") is True
    assert sim.can_receive(phone_a_user, f"media/users/{uid_a}/devices/{dev_a2}/state") is True
    assert sim.can_publish(phone_a_user, f"media/users/{uid_a}/devices/{dev_a1}/control") is True
    assert sim.can_publish(phone_a_user, f"media/users/{uid_a}/devices/{dev_a2}/control") is True

    # Phone MUST NOT publish to state topic (prevents spoofing PC state)
    assert sim.can_publish(phone_a_user, f"media/users/{uid_a}/devices/{dev_a1}/state") is False

    # 4. Cross-Tenant Isolation: User A Phone MUST NOT subscribe or publish to User B
    assert sim.can_subscribe(phone_a_user, f"media/users/{uid_b}/devices/+/state") is False
    assert sim.can_subscribe(phone_a_user, f"media/users/{uid_b}/devices/{dev_b1}/state") is False
    assert sim.can_receive(phone_a_user, f"media/users/{uid_b}/devices/{dev_b1}/state") is False
    assert sim.can_publish(phone_a_user, f"media/users/{uid_b}/devices/{dev_b1}/control") is False

    # 5. Global Wildcard Escalation Prevention
    assert sim.can_subscribe(phone_a_user, "#") is False
    assert sim.can_subscribe(phone_a_user, "media/users/+/devices/+/state") is False
    assert sim.can_subscribe(phone_b_user, f"media/users/{uid_a}/devices/+/state") is False
    assert sim.can_publish(pc_b1_user, f"media/users/{uid_a}/devices/{dev_a1}/state") is False
