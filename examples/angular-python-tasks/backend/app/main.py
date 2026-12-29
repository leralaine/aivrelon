"""The entry point of the backend. Start: uvicorn app.main:app --reload --port 8000"""

from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.db import init_db
from app.services import comments, projects, stats, tags, tasks, users


@asynccontextmanager
async def lifespan(_: FastAPI):
    init_db()
    yield


app = FastAPI(title="Tasks API", version="1.0.0", lifespan=lifespan)

# The Angular dev server runs on another port, so its address is allowed.
app.add_middleware(
    CORSMiddleware,
    allow_origins=["http://localhost:4200"],
    allow_methods=["*"],
    allow_headers=["*"],
)

for service in (users, projects, tasks, comments, tags, stats):
    app.include_router(service.router)


@app.get("/api/health")
def health():
    return {"status": "ok"}
