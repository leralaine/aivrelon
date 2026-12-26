import sqlite3

from fastapi import APIRouter, Depends, HTTPException, Response

from app.db import connect
from app.models import Product, ProductIn

router = APIRouter(prefix="/products", tags=["products"])


def find(connection: sqlite3.Connection, product_id: int) -> Product:
    row = connection.execute("select * from products where id = ?", (product_id,)).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="Товар не найден")
    return Product(**dict(row))


@router.get("", response_model=list[Product])
def all_products(connection: sqlite3.Connection = Depends(connect)) -> list[Product]:
    rows = connection.execute("select * from products order by id").fetchall()
    return [Product(**dict(row)) for row in rows]


@router.get("/{product_id}", response_model=Product)
def one_product(product_id: int, connection: sqlite3.Connection = Depends(connect)) -> Product:
    return find(connection, product_id)


@router.post("", response_model=Product, status_code=201)
def add_product(product: ProductIn, connection: sqlite3.Connection = Depends(connect)) -> Product:
    cursor = connection.execute(
        "insert into products (title, price, stock) values (?, ?, ?)",
        (product.title, product.price, product.stock),
    )
    assert cursor.lastrowid is not None
    return find(connection, cursor.lastrowid)


@router.delete("/{product_id}", status_code=204)
def remove_product(product_id: int, connection: sqlite3.Connection = Depends(connect)) -> Response:
    find(connection, product_id)
    connection.execute("delete from products where id = ?", (product_id,))
    return Response(status_code=204)
