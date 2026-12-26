import pytest
from fastapi.testclient import TestClient

from app.main import app


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("SHOP_DB", str(tmp_path / "test.db"))
    with TestClient(app) as running:
        yield running


def add(client, stock=5):
    return client.post("/products", json={"title": "Чай", "price": 2.5, "stock": stock}).json()


def test_add_and_read(client):
    product = add(client)
    assert client.get(f"/products/{product['id']}").json() == product
    assert client.get("/products").json() == [product]


def test_order_takes_from_stock(client):
    product = add(client)
    order = client.post("/orders", json={"product_id": product["id"], "quantity": 2})
    assert order.status_code == 201 and order.json()["total"] == 5.0
    assert client.get(f"/products/{product['id']}").json()["stock"] == 3


def test_cannot_take_more_than_there_is(client):
    product = add(client, stock=1)
    assert client.post("/orders", json={"product_id": product["id"], "quantity": 2}).status_code == 409
    assert client.get("/orders").json() == []


def test_unknown_and_wrong(client):
    assert client.get("/products/999").status_code == 404
    assert client.post("/products", json={"title": "", "price": -1, "stock": 0}).status_code == 422
