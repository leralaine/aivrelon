"""Хранилище в SQLite из стандартной библиотеки."""

import os
import sqlite3
from collections.abc import Iterator
from contextlib import closing

SCHEMA = """
create table if not exists products (
    id integer primary key autoincrement,
    title text not null,
    price real not null,
    stock integer not null
);
create table if not exists orders (
    id integer primary key autoincrement,
    product_id integer not null references products (id),
    quantity integer not null,
    total real not null
);
"""


def path() -> str:
    return os.environ.get("SHOP_DB", "shop.db")


def init() -> None:
    with closing(sqlite3.connect(path())) as connection:
        connection.executescript(SCHEMA)


def connect() -> Iterator[sqlite3.Connection]:
    """Одно соединение на запрос: всё сделанное сохраняется, только если запрос прошёл без ошибки."""
    connection = sqlite3.connect(path(), check_same_thread=False)
    connection.row_factory = sqlite3.Row
    try:
        yield connection
        connection.commit()
    finally:
        connection.close()
