"""All six services checked over HTTP. The database is temporary, one per test."""

import os
import tempfile

os.environ.setdefault("TASKS_DB", os.path.join(tempfile.mkdtemp(), "test.db"))

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402


def test_users_create_and_list():
    with TestClient(app) as c:
        assert c.post("/api/users", json={"name": "Ana"}).status_code == 201
        assert c.post("/api/users", json={"name": "Ana"}).status_code == 409
        names = [u["name"] for u in c.get("/api/users").json()]
        assert "Ana" in names


def test_projects_crud():
    with TestClient(app) as c:
        p = c.post("/api/projects", json={"name": "Demo", "description": "x"}).json()
        assert c.get(f"/api/projects/{p['id']}").json()["name"] == "Demo"
        assert c.delete(f"/api/projects/{p['id']}").status_code == 204
        assert c.get(f"/api/projects/{p['id']}").status_code == 404


def test_tasks_status_and_validation():
    with TestClient(app) as c:
        p = c.post("/api/projects", json={"name": "T"}).json()
        t = c.post(f"/api/projects/{p['id']}/tasks", json={"title": "Write"}).json()
        assert t["status"] == "todo"
        assert c.patch(f"/api/tasks/{t['id']}", json={"status": "doing"}).json()["status"] == "doing"
        assert c.patch(f"/api/tasks/{t['id']}", json={"status": "bogus"}).status_code == 422
        assert c.delete(f"/api/tasks/{t['id']}").status_code == 204


def test_comments_on_task():
    with TestClient(app) as c:
        p = c.post("/api/projects", json={"name": "C"}).json()
        t = c.post(f"/api/projects/{p['id']}/tasks", json={"title": "Talk"}).json()
        c.post(f"/api/tasks/{t['id']}/comments", json={"body": "Hi"})
        comments = c.get(f"/api/tasks/{t['id']}/comments").json()
        assert [x["body"] for x in comments] == ["Hi"]


def test_tags_attach_and_detach():
    with TestClient(app) as c:
        p = c.post("/api/projects", json={"name": "G"}).json()
        t = c.post(f"/api/projects/{p['id']}/tasks", json={"title": "Tag me"}).json()
        tag = c.post("/api/tags", json={"name": "Urgent"}).json()
        assert tag["name"] == "urgent"
        assert c.put(f"/api/tasks/{t['id']}/tags/{tag['id']}").status_code == 204
        assert c.delete(f"/api/tasks/{t['id']}/tags/{tag['id']}").status_code == 204


def test_stats_counts_by_status():
    with TestClient(app) as c:
        p = c.post("/api/projects", json={"name": "S"}).json()
        a = c.post(f"/api/projects/{p['id']}/tasks", json={"title": "a"}).json()
        c.post(f"/api/projects/{p['id']}/tasks", json={"title": "b"})
        c.patch(f"/api/tasks/{a['id']}", json={"status": "done"})
        stats = c.get(f"/api/projects/{p['id']}/stats").json()
        assert stats["total"] == 2
        assert stats["by_status"] == {"todo": 1, "doing": 0, "done": 1}
