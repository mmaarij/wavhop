import json
import secrets
import socket
import string
import threading
import uuid
from dataclasses import dataclass
from typing import Any, Dict, List, Optional

import paho.mqtt.client as mqtt

from .config import Settings

DYNSEC_CONTROL_TOPIC = "$CONTROL/dynamic-security/v1"
DYNSEC_RESPONSE_TOPIC = "$CONTROL/dynamic-security/v1/response"

PASSWORD_ALPHABET = string.ascii_letters + string.digits


def generate_secure_id(prefix: str, byte_len: int = 6) -> str:
    """Generates an ID like 'usr_9f8a7b6c5d4e' or 'dev_1a2b3c4d5e6f' (12 hex chars)."""
    return f"{prefix}_{secrets.token_hex(byte_len)}"


def generate_high_entropy_password(length: int = 32) -> str:
    """Generates a 32-character cryptographically random alphanumeric password."""
    return "".join(secrets.choice(PASSWORD_ALPHABET) for _ in range(length))


@dataclass(frozen=True)
class ProvisionedIdentity:
    user_id: str
    device_id: str
    device_name: str
    pc_username: str
    pc_password: str
    pc_role_name: str
    phone_username: str
    phone_password: str
    phone_role_name: str
    state_topic: str
    control_topic: str
    phone_state_wildcard: str
    phone_control_wildcard: str


def build_dynsec_commands(identity: ProvisionedIdentity) -> List[Dict[str, Any]]:
    """
    Constructs the atomic batch of Mosquitto Dynamic Security v1 commands for a newly
    registered Windows PC and its paired Android phone credential.

    Strict Least-Privilege Invariants:
    1. PC role (`role_pc_{user_id}_{device_id}`):
       - publishClientSend ONLY on `media/users/{user_id}/devices/{device_id}/state`
       - subscribeLiteral ONLY on `media/users/{user_id}/devices/{device_id}/control`
       - publishClientReceive ONLY on `media/users/{user_id}/devices/{device_id}/control`
    2. Phone role (`role_phone_{user_id}_{device_id}`):
       - subscribePattern ONLY on `media/users/{user_id}/devices/+/state`
       - publishClientReceive ONLY on `media/users/{user_id}/devices/+/state`
       - publishClientSend ONLY on `media/users/{user_id}/devices/+/control`
    """
    return [
        {
            "command": "createRole",
            "rolename": identity.pc_role_name,
            "acls": [
                {
                    "acltype": "publishClientSend",
                    "topic": identity.state_topic,
                    "allow": True,
                    "priority": 10,
                },
                {
                    "acltype": "subscribeLiteral",
                    "topic": identity.control_topic,
                    "allow": True,
                    "priority": 10,
                },
                {
                    "acltype": "publishClientReceive",
                    "topic": identity.control_topic,
                    "allow": True,
                    "priority": 10,
                },
            ],
        },
        {
            "command": "createClient",
            "username": identity.pc_username,
            "password": identity.pc_password,
            "roles": [{"rolename": identity.pc_role_name, "priority": 10}],
        },
        {
            "command": "createRole",
            "rolename": identity.phone_role_name,
            "acls": [
                {
                    "acltype": "subscribePattern",
                    "topic": identity.phone_state_wildcard,
                    "allow": True,
                    "priority": 10,
                },
                {
                    "acltype": "publishClientReceive",
                    "topic": identity.phone_state_wildcard,
                    "allow": True,
                    "priority": 10,
                },
                {
                    "acltype": "publishClientSend",
                    "topic": identity.phone_control_wildcard,
                    "allow": True,
                    "priority": 10,
                },
            ],
        },
        {
            "command": "createClient",
            "username": identity.phone_username,
            "password": identity.phone_password,
            "roles": [{"rolename": identity.phone_role_name, "priority": 10}],
        },
    ]


class DynSecProvisioningError(RuntimeError):
    """Raised when Mosquitto Dynamic Security provisioning fails."""


class MosquittoDynSecClient:
    """
    Admin client that connects to Mosquitto's internal port and executes
    $CONTROL/dynamic-security/v1 commands atomically.
    """

    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def check_broker_reachable(self) -> bool:
        try:
            with socket.create_connection(
                (self._settings.mosquitto_internal_host, self._settings.mosquitto_internal_port),
                timeout=2.0,
            ):
                return True
        except OSError:
            return False

    def provision_device(
        self,
        device_name: str,
        existing_user_id: Optional[str] = None,
    ) -> ProvisionedIdentity:
        user_id = existing_user_id or generate_secure_id("usr", 6)
        device_id = generate_secure_id("dev", 6)

        pc_username = f"mqtt_pc_{device_id}"
        pc_password = generate_high_entropy_password(32)
        pc_role_name = f"role_pc_{user_id}_{device_id}"

        # Matches GEMINI.md QR code schema username format ("mqtt_dev_1a2b3c4d5e6f")
        phone_username = f"mqtt_{device_id}"
        phone_password = generate_high_entropy_password(32)
        phone_role_name = f"role_phone_{user_id}_{device_id}"

        state_topic = f"media/users/{user_id}/devices/{device_id}/state"
        control_topic = f"media/users/{user_id}/devices/{device_id}/control"
        phone_state_wildcard = f"media/users/{user_id}/devices/+/state"
        phone_control_wildcard = f"media/users/{user_id}/devices/+/control"

        identity = ProvisionedIdentity(
            user_id=user_id,
            device_id=device_id,
            device_name=device_name,
            pc_username=pc_username,
            pc_password=pc_password,
            pc_role_name=pc_role_name,
            phone_username=phone_username,
            phone_password=phone_password,
            phone_role_name=phone_role_name,
            state_topic=state_topic,
            control_topic=control_topic,
            phone_state_wildcard=phone_state_wildcard,
            phone_control_wildcard=phone_control_wildcard,
        )

        commands = build_dynsec_commands(identity)
        self._execute_dynsec_commands(commands)
        return identity

    def _execute_dynsec_commands(self, commands: List[Dict[str, Any]]) -> None:
        response_event = threading.Event()
        response_payload: Dict[str, Any] = {}
        connect_error: List[str] = []

        client_id = f"wavhop-api-admin-{uuid.uuid4().hex[:10]}"
        if hasattr(mqtt, "CallbackAPIVersion"):
            client = mqtt.Client(
                callback_api_version=mqtt.CallbackAPIVersion.VERSION1,
                client_id=client_id,
                clean_session=True,
            )
        else:
            client = mqtt.Client(client_id=client_id, clean_session=True)
        client.username_pw_set(
            self._settings.mosquitto_admin_user,
            self._settings.mosquitto_admin_password,
        )

        def on_connect(cli: mqtt.Client, _userdata: Any, _flags: Any, rc: int) -> None:
            if rc != 0:
                connect_error.append(f"MQTT admin connect failed with rc={rc}")
                response_event.set()
                return
            cli.subscribe(DYNSEC_RESPONSE_TOPIC, qos=1)

        def on_subscribe(cli: mqtt.Client, _userdata: Any, _mid: int, _granted_qos: Any) -> None:
            payload = json.dumps({"commands": commands})
            cli.publish(DYNSEC_CONTROL_TOPIC, payload=payload.encode("utf-8"), qos=1)

        def on_message(_cli: mqtt.Client, _userdata: Any, msg: mqtt.MQTTMessage) -> None:
            try:
                data = json.loads(msg.payload.decode("utf-8"))
                response_payload.update(data)
            except Exception as exc:
                response_payload["error"] = f"Invalid JSON from DynSec response: {exc}"
            finally:
                response_event.set()

        client.on_connect = on_connect
        client.on_subscribe = on_subscribe
        client.on_message = on_message

        try:
            client.connect(
                self._settings.mosquitto_internal_host,
                self._settings.mosquitto_internal_port,
                keepalive=15,
            )
            client.loop_start()

            if not response_event.wait(timeout=self._settings.dynsec_timeout_seconds):
                raise DynSecProvisioningError("Timed out waiting for Mosquitto Dynamic Security response")

            if connect_error:
                raise DynSecProvisioningError(connect_error[0])

            if "error" in response_payload:
                raise DynSecProvisioningError(str(response_payload["error"]))

            responses = response_payload.get("responses", [])
            for resp in responses:
                if "error" in resp:
                    raise DynSecProvisioningError(
                        f"DynSec command '{resp.get('command')}' failed: {resp['error']}"
                    )
        except OSError as exc:
            raise DynSecProvisioningError(f"Failed to connect to Mosquitto broker: {exc}") from exc
        finally:
            try:
                client.loop_stop()
                client.disconnect()
            except Exception:
                pass


class MosquittoDynSecPolicySimulator:
    """
    In-memory Mosquitto Dynamic Security policy engine that ingests the exact
    `$CONTROL/dynamic-security/v1` command payloads produced by `build_dynsec_commands`
    and evaluates MQTT topic publish/subscribe ACLs per Mosquitto 2.x specification.
    """

    def __init__(self) -> None:
        self.roles: Dict[str, List[Dict[str, Any]]] = {}
        self.clients: Dict[str, Dict[str, Any]] = {}

    def apply_commands(self, commands: List[Dict[str, Any]]) -> None:
        for cmd in commands:
            action = cmd["command"]
            if action == "createRole":
                self.roles[cmd["rolename"]] = list(cmd.get("acls", []))
            elif action == "createClient":
                self.clients[cmd["username"]] = {
                    "password": cmd["password"],
                    "roles": [r["rolename"] for r in cmd.get("roles", [])],
                }

    def authenticate(self, username: str, password: str) -> bool:
        client = self.clients.get(username)
        if not client:
            return False
        return secrets.compare_digest(client["password"], password)

    def can_publish(self, username: str, topic: str) -> bool:
        """Evaluates publishClientSend ACLs. Wildcards (+ or #) are forbidden in published topics."""
        if "+" in topic or "#" in topic:
            return False
        return self._evaluate(username, "publishClientSend", topic, literal_match=False)

    def can_subscribe(self, username: str, topic_filter: str) -> bool:
        """
        Evaluates subscribeLiteral (for exact topic filters) and subscribePattern
        (for pattern/wildcard topic filters).
        """
        if self._evaluate(username, "subscribeLiteral", topic_filter, literal_match=True):
            return True
        return self._evaluate(username, "subscribePattern", topic_filter, literal_match=False)

    def can_receive(self, username: str, published_topic: str) -> bool:
        """Evaluates publishClientReceive ACLs for broker->client delivery."""
        return self._evaluate(username, "publishClientReceive", published_topic, literal_match=False)

    def _evaluate(self, username: str, acltype: str, target_topic: str, literal_match: bool) -> bool:
        client = self.clients.get(username)
        if not client:
            return False

        for rolename in client["roles"]:
            acls = self.roles.get(rolename, [])
            for acl in acls:
                if acl.get("acltype") != acltype:
                    continue
                rule_topic = acl.get("topic", "")
                matched = (
                    (rule_topic == target_topic)
                    if literal_match
                    else self.mqtt_topic_matches(rule_topic, target_topic)
                )
                if matched:
                    return bool(acl.get("allow", False))
        # Mosquitto Dynamic Security default is deny-all when no ACL matches
        return False

    @staticmethod
    def mqtt_topic_matches(pattern: str, topic: str) -> bool:
        """Implements MQTT v3.1.1 / v5.0 topic filter matching (+ and #)."""
        pattern_parts = pattern.split("/")
        topic_parts = topic.split("/")

        for i, p_part in enumerate(pattern_parts):
            if p_part == "#":
                return i == len(pattern_parts) - 1
            if i >= len(topic_parts):
                return False
            t_part = topic_parts[i]
            if p_part == "+":
                continue
            if p_part != t_part:
                return False

        return len(pattern_parts) == len(topic_parts)
