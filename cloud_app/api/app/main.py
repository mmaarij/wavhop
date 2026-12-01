from typing import Optional
from fastapi import Depends, FastAPI, HTTPException, Request, status
from slowapi import Limiter, _rate_limit_exceeded_handler
from slowapi.errors import RateLimitExceeded
from slowapi.util import get_remote_address

from .config import Settings
from .dynsec_client import DynSecProvisioningError, MosquittoDynSecClient
from .schemas import DeviceRegisterRequest, DeviceRegisterResponse, HealthResponse


def _resolve_client_ip(request: Request) -> str:
    forwarded_for = request.headers.get("X-Forwarded-For")
    if forwarded_for:
        return forwarded_for.split(",")[0].strip()
    real_ip = request.headers.get("X-Real-IP")
    if real_ip:
        return real_ip.strip()
    return get_remote_address(request)


def create_app(
    settings: Optional[Settings] = None,
    dynsec_client: Optional[MosquittoDynSecClient] = None,
) -> FastAPI:
    active_settings = settings or Settings.from_env()
    active_dynsec = dynsec_client or MosquittoDynSecClient(active_settings)
    app_limiter = Limiter(key_func=_resolve_client_ip)

    app = FastAPI(
        title="Wavhop Cloud Provisioning API",
        description="Zero-config MQTT Dynamic Security credential provisioner for Wavhop E2EE Media Bridge.",
        version="1.0.0",
        docs_url=None,
        redoc_url=None,
    )

    app.state.limiter = app_limiter
    app.state.settings = active_settings
    app.state.dynsec_client = active_dynsec
    app.add_exception_handler(RateLimitExceeded, _rate_limit_exceeded_handler)

    def get_settings(request: Request) -> Settings:
        return request.app.state.settings

    def get_dynsec_client(request: Request) -> MosquittoDynSecClient:
        return request.app.state.dynsec_client

    @app.get("/health", response_model=HealthResponse, tags=["Health"])
    async def health_check(
        client: MosquittoDynSecClient = Depends(get_dynsec_client),
    ) -> HealthResponse:
        reachable = client.check_broker_reachable()
        return HealthResponse(
            status="ok" if reachable else "degraded",
            broker_reachable=reachable,
        )

    @app.post(
        "/api/v1/devices/register",
        response_model=DeviceRegisterResponse,
        status_code=status.HTTP_201_CREATED,
        tags=["Provisioning"],
    )
    @app_limiter.limit(active_settings.registration_rate_limit)
    async def register_device(
        request: Request,
        payload: DeviceRegisterRequest,
        cfg: Settings = Depends(get_settings),
        client: MosquittoDynSecClient = Depends(get_dynsec_client),
    ) -> DeviceRegisterResponse:
        try:
            identity = client.provision_device(
                device_name=payload.device_name,
                existing_user_id=payload.existing_user_id,
            )
        except DynSecProvisioningError as exc:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail=f"Broker provisioning unavailable: {exc}",
            ) from exc

        return DeviceRegisterResponse(
            v=1,
            broker=cfg.public_broker_url,
            user_id=identity.user_id,
            device_id=identity.device_id,
            device_name=identity.device_name,
            username=identity.phone_username,
            password=identity.phone_password,
            pc_username=identity.pc_username,
            pc_password=identity.pc_password,
            state_topic=identity.state_topic,
            control_topic=identity.control_topic,
        )

    return app


app = create_app()
