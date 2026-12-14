"""Authentication routes: Register, Login, Profile."""

from fastapi import APIRouter, Depends, HTTPException, status

from ..deps import AppRuntime, get_current_user, get_runtime
from ..schemas import LoginRequest, RegisterRequest
from ..security import create_jwt_token, verify_password

router = APIRouter(prefix="/api/v1/auth", tags=["Authentication"])


@router.post("/register", status_code=status.HTTP_201_CREATED)
def register(body: RegisterRequest, runtime: AppRuntime = Depends(get_runtime)):
    existing = runtime.db.get_user_by_email(body.email)
    if existing:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Email is already registered.")
    user = runtime.db.create_user(email=body.email, password=body.password, full_name=body.full_name, role="user")
    token = create_jwt_token(
        {"sub": str(user["id"]), "email": user["email"], "role": user["role"]},
        secret=runtime.settings.jwt_secret,
        expire_minutes=runtime.settings.jwt_expire_minutes,
    )
    return {
        "access_token": token,
        "token_type": "bearer",
        "user": {
            "id": user["id"],
            "email": user["email"],
            "full_name": user["full_name"],
            "role": user["role"],
        },
    }


@router.post("/login")
def login(body: LoginRequest, runtime: AppRuntime = Depends(get_runtime)):
    user = runtime.db.get_user_by_email(body.email)
    if not user or not verify_password(body.password, user["password_hash"]):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid email or password.")
    if not user["is_active"]:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Account disabled by administrator.")
    token = create_jwt_token(
        {"sub": str(user["id"]), "email": user["email"], "role": user["role"]},
        secret=runtime.settings.jwt_secret,
        expire_minutes=runtime.settings.jwt_expire_minutes,
    )
    return {
        "access_token": token,
        "token_type": "bearer",
        "user": {
            "id": user["id"],
            "email": user["email"],
            "full_name": user["full_name"],
            "role": user["role"],
        },
    }


@router.get("/me")
def me(user=Depends(get_current_user), runtime: AppRuntime = Depends(get_runtime)):
    acc = runtime.db.get_developer_account(user["id"])
    return {
        "id": user["id"],
        "email": user["email"],
        "full_name": user["full_name"],
        "role": user["role"],
        "account": acc,
    }
