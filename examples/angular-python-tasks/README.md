# Example: tasks in Angular and Python (aivrelon-102)

An Angular frontend, a FastAPI backend of six services, an SQLite database through SQLAlchemy. A project to open and
change in aivrelon.

## Backend services

| Service | File | Routes |
| --- | --- | --- |
| users | `backend/app/services/users.py` | `/api/users` |
| projects | `backend/app/services/projects.py` | `/api/projects` |
| tasks | `backend/app/services/tasks.py` | `/api/projects/{id}/tasks`, `/api/tasks/{id}` |
| comments | `backend/app/services/comments.py` | `/api/tasks/{id}/comments` |
| tags | `backend/app/services/tags.py` | `/api/tags`, `/api/tasks/{id}/tags/{tag_id}` |
| stats | `backend/app/services/stats.py` | `/api/projects/{id}/stats` |

Frontend pages: the list of projects (`frontend/src/app/pages/projects-page.*`) and a project with columns of tasks,
comments, tags and a summary (`frontend/src/app/pages/project-page.*`).

## Start

Backend (needs Python 3.12; `pydantic-core` does not install on 3.15):

```bash
cd backend
python3.12 -m venv .venv
./.venv/bin/pip install -r requirements.txt
./.venv/bin/python -m pytest -q
./.venv/bin/uvicorn app.main:app --reload --port 8000
```

Frontend (another terminal):

```bash
cd frontend
npm install
npm start
```

Open <http://localhost:4200>. Requests to `/api` go to port 8000 through `frontend/proxy.conf.json`. The database is
made in `backend/tasks.db`.
