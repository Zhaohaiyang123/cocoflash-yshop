"""Synthetic, loopback-only catalog for the mini-program preview."""
from http.server import BaseHTTPRequestHandler, HTTPServer
import json


def dimension(key, name, unit=""):
    return {"key": key, "name": name, "unit": unit}


def sku(sku_id, values, stock, price, buyable=True, reason=""):
    return {
        "id": sku_id, "values": values, "availableBoxes": stock,
        "priceFen": price, "buyable": buyable, "reason": reason,
    }


PRODUCTS = [
    {
        "id": 1, "displayName": "云柔日抛", "description": "本地四维样本",
        "image": "", "category": "日抛",
        "registration": {"required": True, "number": "TEST-LOCAL-A", "documentUrl": "/app-api/product/cocoflash/demo-document", "validUntil": "2030-12-31"},
        "dimensions": [dimension("diameter", "镜片直径", "mm"),
                       dimension("color", "花色"), dimension("power", "度数"),
                       dimension("period", "抛期")],
        "skus": [
            sku(11, {"diameter": "14.2", "color": "棕色", "power": "0", "period": "日抛"}, 12, 8800),
            sku(12, {"diameter": "14.2", "color": "棕色", "power": "200", "period": "日抛"}, 0, 8800, False, "缺货"),
            sku(13, {"diameter": "14.5", "color": "灰色", "power": "0", "period": "日抛"}, None, 9200, False, "库存待查"),
        ],
    },
    {
        "id": 2, "displayName": "微光彩片", "description": "本地三维样本",
        "image": "", "category": "月抛",
        "dimensions": [dimension("diameter", "镜片直径", "mm"),
                       dimension("color", "花色"), dimension("period", "抛期")],
        "skus": [
            sku(21, {"diameter": "14.0", "color": "茶色", "period": "月抛"}, 8, 6600),
            sku(22, {"diameter": "14.0", "color": "灰色", "period": "月抛"}, 4, 6600),
        ],
    },
    {
        "id": 3, "displayName": "随行护理盒", "description": "本地单规格样本",
        "image": "", "category": "配件", "dimensions": [dimension("pack", "包装")],
        "skus": [sku(31, {"pack": "单个装"}, 16, 1800)],
    },
    {
        "id": 4, "displayName": "资料待补", "description": "本地缺字段样本",
        "image": "", "category": "日抛",
        "dimensions": [dimension("color", "花色"), dimension("power", "度数")],
        "skus": [sku(41, {"color": "棕色"}, None, None, False, "规格待补充")],
    },
]


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/app-api/product/cocoflash/demo-document.txt":
            data = "合成本地演示资料\n这是测试用文字，不是产品注册证，也不是医疗证明。".encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.end_headers()
            self.wfile.write(data)
            return
        if self.path.split("?")[0] != "/app-api/product/cocoflash/catalog":
            self.send_error(404)
            return
        data = json.dumps({"code": 0, "data": PRODUCTS, "msg": ""}, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    HTTPServer(("127.0.0.1", 48132), Handler).serve_forever()
