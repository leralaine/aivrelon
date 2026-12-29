"""The comments service: comments on tasks."""

from datetime import datetime

from fastapi import APIRouter, Depends, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.db import get_db
from app.models import Comment
from app.services.tasks import get_task_or_404

router = APIRouter(tags=["comments"])


class CommentIn(BaseModel):
    body: str = Field(min_length=1, max_length=2000)
    author_id: int | None = None


class CommentOut(BaseModel):
    id: int
    task_id: int
    author_id: int | None
    body: str
    created_at: datetime

    model_config = {"from_attributes": True}


@router.get("/api/tasks/{task_id}/comments", response_model=list[CommentOut])
def list_comments(task_id: int, db: Session = Depends(get_db)):
    get_task_or_404(db, task_id)
    return db.scalars(select(Comment).where(Comment.task_id == task_id).order_by(Comment.id)).all()


@router.post("/api/tasks/{task_id}/comments", response_model=CommentOut, status_code=status.HTTP_201_CREATED)
def add_comment(task_id: int, data: CommentIn, db: Session = Depends(get_db)):
    get_task_or_404(db, task_id)
    comment = Comment(task_id=task_id, author_id=data.author_id, body=data.body.strip())
    db.add(comment)
    db.commit()
    db.refresh(comment)
    return comment
