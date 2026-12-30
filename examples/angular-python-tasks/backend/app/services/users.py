"""The users service: users."""

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.db import get_db
from app.models import User

router = APIRouter(prefix="/api/users", tags=["users"])


class UserIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)


class UserOut(BaseModel):
    id: int
    name: str


@router.get("", response_model=list[UserOut])
def list_users(db: Session = Depends(get_db)):
    return db.scalars(select(User).order_by(User.name)).all()


@router.post("", response_model=UserOut, status_code=status.HTTP_201_CREATED)
def create_user(data: UserIn, db: Session = Depends(get_db)):
    name = data.name.strip()
    if db.scalar(select(User).where(User.name == name)):
        raise HTTPException(status.HTTP_409_CONFLICT, "A user with this name exists already")
    user = User(name=name)
    db.add(user)
    db.commit()
    db.refresh(user)
    return user
