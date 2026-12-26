from pydantic import BaseModel, Field


class ProductIn(BaseModel):
    title: str = Field(min_length=1, max_length=100)
    price: float = Field(gt=0)
    stock: int = Field(ge=0)


class Product(ProductIn):
    id: int


class OrderIn(BaseModel):
    product_id: int
    quantity: int = Field(gt=0)


class Order(OrderIn):
    id: int
    total: float
