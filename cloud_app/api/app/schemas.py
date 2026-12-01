import re
from typing import Optional
from pydantic import BaseModel, ConfigDict, Field, field_validator

USER_ID_PATTERN = re.compile(r"^usr_[a-f0-9]{12,32}$")


class DeviceRegisterRequest(BaseModel):
    """
    Request payload for POST /api/v1/devices/register.
    Strictly forbids extra fields (e.g. aes_key must NEVER be sent to cloud_app).
    """

    model_config = ConfigDict(extra="forbid")

    device_name: str = Field(
        ...,
        min_length=1,
        max_length=64,
        description="Human-readable friendly name of the Windows PC (e.g., \"Maarij's Laptop\").",
    )
    existing_user_id: Optional[str] = Field(
        default=None,
        description="Optional existing user_id when adding a second PC to an existing user group.",
    )

    @field_validator("device_name")
    @classmethod
    def validate_device_name(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("device_name cannot be blank or whitespace only")
        return cleaned

    @field_validator("existing_user_id")
    @classmethod
    def validate_existing_user_id(cls, value: Optional[str]) -> Optional[str]:
        if value is None or value == "":
            return None
        if not USER_ID_PATTERN.match(value):
            raise ValueError("existing_user_id must match pattern '^usr_[a-f0-9]{12,32}$'")
        return value


class MqttCredentialPair(BaseModel):
    username: str
    password: str


class DeviceRegisterResponse(BaseModel):
    """
    Provisioned identifiers and least-privilege MQTT credentials.
    Note: The 256-bit aes_key is NEVER generated or returned by cloud_app.
    """

    v: int = 1
    broker: str
    user_id: str
    device_id: str
    device_name: str
    # Primary QR code credentials (used by Android phone to subscribe to state & publish control)
    username: str
    password: str
    # Dedicated PC credentials (used by Windows PC to publish state & subscribe to control)
    pc_username: str
    pc_password: str
    state_topic: str
    control_topic: str


class HealthResponse(BaseModel):
    status: str
    broker_reachable: bool
