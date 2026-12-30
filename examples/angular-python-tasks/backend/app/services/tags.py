"""The tags service: tags and which tasks they are on."""

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.db import get_db
from app.models import Tag
from app.services.tasks import get_task_or_404

router = APIRouter(tags=["tags"])


class TagIn(BaseModel):
    name: str = Field(min_length=1, max_length=50)


class TagOut(BaseModel):
    id: int
    name: str


@router.get("/api/tags", response_model=list[TagOut])
def list_tags(db: Session = Depends(get_db)):
    return db.scalars(select(Tag).order_by(Tag.name)).all()


@router.post("/api/tags", response_model=TagOut, status_code=status.HTTP_201_CREATED)
def create_tag(data: TagIn, db: Session = Depends(get_db)):
    name = data.name.strip().lower()
    if db.scalar(select(Tag).where(Tag.name == name)):
        raise HTTPException(status.HTTP_409_CONFLICT, "This tag exists already")
    tag = Tag(name=name)
    db.add(tag)
    db.commit()
    db.refresh(tag)
    return tag


@router.put("/api/tasks/{task_id}/tags/{tag_id}", status_code=status.HTTP_204_NO_CONTENT)
def attach_tag(task_id: int, tag_id: int, db: Session = Depends(get_db)):
    task = get_task_or_404(db, task_id)
    tag = db.get(Tag, tag_id)
    if tag is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Tag not found")
    if tag not in task.tags:
        task.tags.append(tag)
        db.commit()


@router.delete("/api/tasks/{task_id}/tags/{tag_id}", status_code=status.HTTP_204_NO_CONTENT)
def detach_tag(task_id: int, tag_id: int, db: Session = Depends(get_db)):
    task = get_task_or_404(db, task_id)
    task.tags = [t for t in task.tags if t.id != tag_id]
    db.commit()
