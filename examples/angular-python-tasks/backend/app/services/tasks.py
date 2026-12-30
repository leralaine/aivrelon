"""The tasks service: tasks inside a project."""

from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.db import get_db
from app.models import Task
from app.services.projects import get_project_or_404

router = APIRouter(tags=["tasks"])


class TaskIn(BaseModel):
    title: str = Field(min_length=1, max_length=300)


class TaskStatusIn(BaseModel):
    status: Literal["todo", "doing", "done"]


class TaskOut(BaseModel):
    id: int
    project_id: int
    title: str
    status: str

    model_config = {"from_attributes": True}


def get_task_or_404(db: Session, task_id: int) -> Task:
    task = db.get(Task, task_id)
    if task is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Task not found")
    return task


@router.get("/api/projects/{project_id}/tasks", response_model=list[TaskOut])
def list_tasks(project_id: int, db: Session = Depends(get_db)):
    get_project_or_404(db, project_id)
    return db.scalars(select(Task).where(Task.project_id == project_id).order_by(Task.id)).all()


@router.post("/api/projects/{project_id}/tasks", response_model=TaskOut, status_code=status.HTTP_201_CREATED)
def create_task(project_id: int, data: TaskIn, db: Session = Depends(get_db)):
    get_project_or_404(db, project_id)
    task = Task(project_id=project_id, title=data.title.strip(), status="todo")
    db.add(task)
    db.commit()
    db.refresh(task)
    return task


@router.patch("/api/tasks/{task_id}", response_model=TaskOut)
def change_status(task_id: int, data: TaskStatusIn, db: Session = Depends(get_db)):
    task = get_task_or_404(db, task_id)
    task.status = data.status
    db.commit()
    db.refresh(task)
    return task


@router.delete("/api/tasks/{task_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_task(task_id: int, db: Session = Depends(get_db)):
    db.delete(get_task_or_404(db, task_id))
    db.commit()
