import sqlite3

from fastapi import APIRouter, Depends, HTTPException

from app.db import connect
from app.models import Order, OrderIn
from app.routers.products import find

router = APIRouter(prefix="/orders", tags=["orders"])


@router.post("", response_model=Order, status_code=201)
def add_order(order: OrderIn, connection: sqlite3.Connection = Depends(connect)) -> Order:
    product = find(connection, order.product_id)
    # Остаток уменьшается одним запросом, чтобы два покупателя не взяли последний товар вдвоём.
    taken = connection.execute(
        "update products set stock = stock - ? where id = ? and stock >= ?",
        (order.quantity, order.product_id, order.quantity),
    )
    if taken.rowcount == 0:
        raise HTTPException(status_code=409, detail="Столько товара нет")
    total = round(product.price * order.quantity, 2)
    cursor = connection.execute(
        "insert into orders (product_id, quantity, total) values (?, ?, ?)",
        (order.product_id, order.quantity, total),
    )
    assert cursor.lastrowid is not None
    return Order(id=cursor.lastrowid, product_id=order.product_id, quantity=order.quantity, total=total)


@router.get("", response_model=list[Order])
def all_orders(connection: sqlite3.Connection = Depends(connect)) -> list[Order]:
    rows = connection.execute("select * from orders order by id").fetchall()
    return [Order(**dict(row)) for row in rows]
