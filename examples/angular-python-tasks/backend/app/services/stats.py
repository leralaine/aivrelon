"""The stats service: a summary of a project."""

from fastapi import APIRouter, Depends
from pydantic import BaseModel
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.db import get_db
from app.models import STATUSES, Task
from app.services.projects import get_project_or_404

router = APIRouter(prefix="/api/projects/{project_id}/stats", tags=["stats"])


class StatsOut(BaseModel):
    project_id: int
    total: int
    by_status: dict[str, int]


@router.get("", response_model=StatsOut)
def project_stats(project_id: int, db: Session = Depends(get_db)):
    get_project_or_404(db, project_id)
    rows = db.execute(
        select(Task.status, func.count(Task.id))
        .where(Task.project_id == project_id)
        .group_by(Task.status)
    ).all()
    counts = {s: 0 for s in STATUSES}
    counts.update({status: count for status, count in rows})
    return StatsOut(project_id=project_id, total=sum(counts.values()), by_status=counts)
