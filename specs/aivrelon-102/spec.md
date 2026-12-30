# aivrelon-102: An example in Angular and Python with a database

Problem: there was no example of a whole web application (frontend, services, database) to open and change in aivrelon.

What changes: `examples/angular-python-tasks/`: an Angular frontend (standalone components, two pages) and a FastAPI
backend of six services (users, projects, tasks, comments, tags, stats) over SQLite through SQLAlchemy; the tables are
made by `create_all` on the first start. The core of aivrelon (`src/`) does not change. Not included: sign-in, roles,
deployment, Docker, Alembic migrations.

How we check: `pytest` of the backend (every service over HTTP) and `npm run build` of the frontend.
