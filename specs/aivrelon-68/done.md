# aivrelon-68: what was done

Remark D-02: the Database and Docker panels were demonstrational, now they are real.

- **Database**: finds SQLite files in the project and PostgreSQL in running containers by itself; PostgreSQL can be added by
  address (without a password: psql takes it from `~/.pgpass`). Tables, queries, results as a table (first 500 rows).
  Read only until the "Allow changes" checkbox is set; a changing query is confirmed once more.
- **Docker**: real containers, Start/Stop/Restart, logs, Up/Stop for the project's compose file.
- Instead of invented rows AI receives only names of tables and columns, and only if that is allowed.

Checked by tests on real SQLite and in the window (database found, the message "Docker is not running"). Not checked with real PostgreSQL and
a running Docker: there is no psql on the computer, Docker was not running. There is no MySQL.
