const html = (strings, ...values) =>
  strings.reduce(
    (result, part, index) => result + part + (values[index] ?? ""),
    "",
  );

const products = [
  {
    id: "SKU-1001",
    name: "柔雾棕 日抛隐形眼镜",
    spec: "-1.00 / 10 片装",
    retail: 8800,
    store: 7600,
    wholesale: 6900,
    status: "已上架",
    photo: "棕色镜片示意图",
    stock: 32,
  },
  {
    id: "SKU-1002",
    name: "琥珀灰 日抛隐形眼镜",
    spec: "-2.00 / 10 片装",
    retail: 9800,
    store: 8400,
    wholesale: 7500,
    status: "未上架",
    photo: "灰色镜片示意图",
    stock: 18,
  },
  {
    id: "SKU-1003",
    name: "自然棕 月抛隐形眼镜",
    spec: "0.00 / 2 片装",
    retail: 6800,
    store: null,
    wholesale: null,
    status: "未上架",
    photo: "待补充",
    stock: 0,
  },
];
let state = {
  page: "products",
  query: "",
  filter: "全部",
  sync: "完成",
  edit: null,
  error: "",
  orderQuery: "",
};
const app = document.querySelector("#app");
const esc = (s) =>
  String(s).replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
const iconPaths = {
  products:
    '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  orders: '<path d="M5 3h14v18H5zM8 8h8M8 12h8M8 16h5"/>',
  sync: '<path d="M20 7a8 8 0 0 0-14-2L3 8m0-5v5h5M4 17a8 8 0 0 0 14 2l3-3m0 5v-5h-5"/>',
};
const icon = (name) =>
  `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${iconPaths[name]}</svg>`;
const formatFen = (fen) => {
  const yuan = Math.floor(fen / 100);
  const remainder = fen % 100;
  return remainder
    ? `${yuan}.${String(remainder).padStart(2, "0")}`
    : String(yuan);
};
const price = (value) =>
  value == null
    ? '<span class="missing">待定价 · 不可购买</span>'
    : `¥${formatFen(value)}`;
// Prices are stored in integer fen, matching the application's positive int range.
function parsePrice(raw) {
  if (!raw) return null;
  if (!/^\d+(?:\.\d{1,2})?$/.test(raw)) return NaN;
  const [yuan, fraction = ""] = raw.split(".");
  const fen = BigInt(yuan) * 100n + BigInt(fraction.padEnd(2, "0"));
  return fen >= 1n && fen <= 2147483647n ? Number(fen) : NaN;
}
function shell() {
  return html`<div class="shell">
      <aside class="sidebar">
        <div class="brand">
          coco<span>flash</span><small>商城运营工作台</small>
        </div>
        <div class="nav-label">日常运营</div>
        <button
          data-page="products"
          class="${state.page === "products" ? "active" : ""}"
        >
          <span>${icon("products")}</span>商品管理</button
        ><button
          data-page="orders"
          class="${state.page === "orders" ? "active" : ""}"
        >
          <span>${icon("orders")}</span>订单查询
        </button>
        <div class="nav-label">工作提示</div>
        <button
          data-page="sync"
          class="${state.page === "sync" ? "active" : ""}"
        >
          <span>${icon("sync")}</span>同步记录
        </button>
      </aside>
      <div class="main">
        <header class="top">
          <span
            >商城管理 /
            <b
              >${{ products: "商品管理", orders: "订单查询", sync: "同步记录" }[
                state.page
              ]}</b
            ></span
          ><span>设计预览 · 示例员工</span>
        </header>
        <main class="body">
          ${state.page === "products"
            ? productPage()
            : state.page === "orders"
              ? orderPage()
              : syncPage()}
        </main>
      </div>
    </div>
    ${state.edit !== null ? editor() : ""}`;
}
function syncBlock() {
  return html`<section class="panel">
    <div class="sync">
      <div class="sync-icon">${icon("sync")}</div>
      <div class="sync-text">
        <b
          >吉客云商品同步
          <span class="status ${state.sync === "完成" ? "" : "draft"}"
            >${state.sync}</span
          ></b
        >
        <p class="muted">
          范围：示例销售仓 · 上次尝试 2026-12-12 10:30 · 本地演示
        </p>
      </div>
      <button class="button" id="sync">
        ${state.sync === "同步中"
          ? "正在同步…"
          : state.sync === "失败"
            ? "重试同步"
            : "模拟同步失败"}
      </button>
    </div>
    ${state.sync === "失败"
      ? '<div class="warning">部分商品读取失败：示例第 2 页暂不可用。已保留上次完整结果，请重试；失败前的数据不会被清空。</div>'
      : ""}
  </section>`;
}
function productPage() {
  let list = products.filter(
    (p) =>
      (p.name.includes(state.query) ||
        p.id.toLowerCase().includes(state.query.toLowerCase())) &&
      (state.filter === "全部" || p.status === state.filter),
  );
  return html`<div class="heading">
      <div>
        <h1>商品管理</h1>
        <p>维护商品展示、价格与上架状态；规格和库存来自吉客云。</p>
      </div>
      <button class="button primary" id="sync-top">模拟同步失败</button>
    </div>
    ${syncBlock()}
    <section class="panel">
      <div class="filters">
        <label
          >商品名称 / SKU<input
            id="query"
            placeholder="输入名称或 SKU"
            value="${esc(state.query)}" /></label
        ><label
          >上架状态<select id="filter">
            ${["全部", "已上架", "未上架"]
              .map(
                (x) =>
                  `<option ${x === state.filter ? "selected" : ""}>${x}</option>`,
              )
              .join("")}
          </select></label
        ><button class="button primary" id="search">查询</button
        ><button class="button" id="reset">重置</button>
      </div>
      <div class="tablewrap">
        <table>
          <thead>
            <tr>
              <th>商品 / SKU</th>
              <th>规格</th>
              <th>零售价</th>
              <th>门店价</th>
              <th>批发价</th>
              <th>库存（只读）</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            ${list
              .map(
                (p) =>
                  `<tr><td><div class="goods-cell"><span class="thumb ${p.photo === "待补充" ? "no-photo" : p.photo === "灰色镜片示意图" ? "photo-gray" : "photo-brown"}" aria-hidden="true">${p.photo === "待补充" ? "待补图" : ""}</span><div><b>${p.name}</b><span class="muted">${p.id}</span></div></div></td><td>${p.spec}</td><td>${price(p.retail)}</td><td>${price(p.store)}</td><td>${price(p.wholesale)}</td><td>${p.stock} 盒</td><td><span class="status ${p.status === "未上架" ? "draft" : ""}">${p.status}</span></td><td><button class="text" data-edit="${p.id}">编辑</button></td></tr>`,
              )
              .join("")}
          </tbody>
        </table>
        ${list.length
          ? ""
          : '<div class="empty">没有找到商品，请调整搜索条件。</div>'}
      </div>
      <div class="tablefoot">
        共 ${list.length} 条 SKU · 价格和库存均为示例数据
      </div>
    </section>`;
}
function editor() {
  let p = products.find((x) => x.id === state.edit);
  return html`<div class="modal-bg">
    <section
      class="modal"
      role="dialog"
      aria-modal="true"
      aria-label="编辑商品"
    >
      <div class="modal-head">
        <h2>编辑商品</h2>
        <button class="text" id="close">关闭 ✕</button>
      </div>
      <div class="form">
        <div class="full notice">
          ${p.name} · ${p.id} · ${p.spec}<br />ERP
          规格和库存只读；以下资料仅在本页演示。<br />价格可按身份留空：该身份无法购买此规格，其他已定价身份不受影响。上架至少需要一项有效价格和商品图片。
        </div>
        <label
          >零售价（元）<input
            id="retail"
            type="text"
            inputmode="decimal"
            value="${p.retail == null ? "" : formatFen(p.retail)}"
            placeholder="待定价" /></label
        ><label
          >门店价（元）<input
            id="store"
            type="text"
            inputmode="decimal"
            value="${p.store == null ? "" : formatFen(p.store)}"
            placeholder="待定价" /></label
        ><label
          >批发价（元）<input
            id="wholesale"
            type="text"
            inputmode="decimal"
            value="${p.wholesale == null ? "" : formatFen(p.wholesale)}"
            placeholder="待定价" /></label
        ><label
          >商品图片<select id="photo">
            ${["待补充", "棕色镜片示意图", "灰色镜片示意图"]
              .map(
                (value) =>
                  `<option ${value === p.photo ? "selected" : ""}>${value}</option>`,
              )
              .join("")}
          </select></label
        ><label
          >上架状态<select id="status">
            <option ${p.status === "未上架" ? "selected" : ""}>未上架</option>
            <option ${p.status === "已上架" ? "selected" : ""}>已上架</option>
          </select></label
        >
        <div class="full error">${esc(state.error)}</div>
      </div>
      <div class="modal-foot">
        <button class="button" id="cancel">取消</button
        ><button class="button primary" id="save">保存示例</button>
      </div>
    </section>
  </div>`;
}
function orderPage() {
  return html`<div class="heading">
      <div>
        <h1>订单查询</h1>
        <p>按商城单号、ERP 单号、微信交易号或运单号查询。</p>
      </div>
    </div>
    <section class="panel">
      <div class="filters">
        <label
          >交易或物流单号<input
            id="order-query"
            placeholder="试试 CF202612120001"
            value="${esc(state.orderQuery)}" /></label
        ><button class="button primary" id="order-search">查询</button>
      </div>
      ${state.orderQuery
        ? state.orderQuery === "CF202612120001" ||
          state.orderQuery === "SF100000001" ||
          state.orderQuery === "SF100000002"
          ? `<div style="padding:0 20px 20px"><h3>订单 CF202612120001 <span class="status">部分发货</span></h3><p class="muted">实付 ¥264 · 示例数据</p><div class="parcel"><b>包裹 1 · 运输中</b><p>顺丰 SF100000001 · 柔雾棕 -1.00 × 1 盒</p><p class="muted">批号：示例批次 1</p></div><div class="parcel"><b>包裹 2 · 已揽收</b><p>顺丰 SF100000002 · 柔雾棕 -2.00 × 2 盒</p><p class="muted">批号：示例批次 2</p></div></div>`
          : '<div class="empty">没有找到订单，请核对单号。</div>'
        : '<div class="empty">输入单号后查询示例订单</div>'}
    </section>`;
}
function syncPage() {
  return html`<div class="heading">
      <div>
        <h1>同步记录</h1>
        <p>查看商品同步范围、进度和异常原因。</p>
      </div>
    </div>
    ${syncBlock()}`;
}
function render() {
  app.innerHTML = shell();
}
function startSync(forceFailure = false) {
  const result = forceFailure || state.sync !== "失败" ? "失败" : "完成";
  state.sync = "同步中";
  render();
  setTimeout(() => {
    state.sync = result;
    render();
  }, 800);
}
app.addEventListener("click", (e) => {
  let b = e.target.closest("button");
  if (!b) return;
  if (b.dataset.page) {
    state.page = b.dataset.page;
    render();
  } else if (b.id === "sync" || b.id === "sync-top")
    startSync(b.id === "sync-top");
  else if (b.id === "search") {
    state.query = document.querySelector("#query").value.trim();
    state.filter = document.querySelector("#filter").value;
    render();
  } else if (b.id === "reset") {
    state.query = "";
    state.filter = "全部";
    render();
  } else if (b.dataset.edit) {
    state.edit = b.dataset.edit;
    state.error = "";
    render();
  } else if (b.id === "close" || b.id === "cancel") {
    state.edit = null;
    render();
  } else if (b.id === "save") {
    let p = products.find((x) => x.id === state.edit),
      fields = ["retail", "store", "wholesale"],
      raw = fields.map((x) => document.getElementById(x).value.trim()),
      photo = document.querySelector("#photo").value.trim(),
      status = document.querySelector("#status").value;
    const roles = ["零售顾客", "门店", "批发客户"];
    const values = raw.map(parsePrice);
    const invalid = values.findIndex((value) => Number.isNaN(value));
    if (invalid !== -1) {
      document.querySelector(".error").textContent =
        `${roles[invalid]}的价格须大于 0，最多两位小数，且不能超过 21474836.47 元；留空表示该身份不可购买。`;
      return;
    }
    if (status === "已上架" && values.every((value) => value === null)) {
      document.querySelector(".error").textContent =
        "上架前请至少设置一种身份的价格。";
      return;
    }
    if (status === "已上架" && (!photo || photo === "待补充")) {
      document.querySelector(".error").textContent = "上架前请补充商品图片。";
      return;
    }
    fields.forEach((x, i) => (p[x] = values[i]));
    p.photo = photo;
    p.status = status;
    state.edit = null;
    render();
  } else if (b.id === "order-search") {
    state.orderQuery = document.querySelector("#order-query").value.trim();
    render();
  }
});
render();
