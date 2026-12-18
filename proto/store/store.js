const html = (strings, ...values) =>
  strings.reduce(
    (result, part, index) => result + part + (values[index] ?? ""),
    "",
  );

const products = [
  {
    id: 1,
    name: "柔雾棕 日抛隐形眼镜",
    desc: "日抛 · 10 片装",
    category: "日抛",
    price: 8800,
    alt: false,
  },
  {
    id: 2,
    name: "琥珀灰 日抛隐形眼镜",
    desc: "日抛 · 10 片装",
    category: "日抛",
    price: 9800,
    alt: true,
  },
  {
    id: 3,
    name: "自然棕 月抛隐形眼镜",
    desc: "月抛 · 2 片装",
    category: "月抛",
    price: 6800,
    alt: true,
  },
  {
    id: 4,
    name: "清新镜盒",
    desc: "护理用品 · 1 个",
    category: "护理用品",
    price: 3900,
    alt: false,
  },
];
const state = {
  page: "catalog",
  category: "全部",
  query: "",
  product: products[0],
  power: "",
  cart: [],
  orders: [{ id: "CF202612120001", status: "部分发货", total: 26400 }],
  nextOrder: 2,
  address: "示例收货人 · 138****0000\n上海市示例区示例路 18 号",
  qualification: "未提交",
  orderFilter: "全部订单",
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
const icons = {
  home: '<path d="M3 10.5 12 3l9 7.5V21h-6v-6H9v6H3z"/>',
  catalog:
    '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  orders: '<path d="M5 3h14v18H5zM8 8h8M8 12h8M8 16h5"/>',
  profile:
    '<circle cx="12" cy="8" r="4"/><path d="M4 21c0-4 3-6 8-6s8 2 8 6"/>',
  cart: '<path d="M3 4h2l2 11h11l3-8H6M9 20h.01M18 20h.01"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 4 4"/>',
};
const icon = (name) =>
  `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${icons[name]}</svg>`;
const formatFen = (fen) => {
  const yuan = Math.floor(fen / 100);
  const remainder = fen % 100;
  return remainder
    ? `${yuan}.${String(remainder).padStart(2, "0")}`
    : String(yuan);
};
const cartCount = () => state.cart.reduce((sum, item) => sum + item.qty, 0);
const nav = () =>
  `<nav class="nav" aria-label="主导航">${[
    ["catalog", "catalog", "选购"],
    ["orders", "orders", "订单"],
    ["profile", "profile", "我的"],
  ]
    .map(
      ([id, i, n]) =>
        `<button data-page="${id}" class="${state.page === id ? "active" : ""}">${icon(i)}${n}</button>`,
    )
    .join("")}</nav>`;
const head = (title, back = "catalog") =>
  `<div class="pagehead"><button class="back" data-page="${back}" aria-label="返回">‹</button><h1>${title}</h1></div>`;
const img = (p, extra = "") =>
  `<div class="product-img photo-${p.id} ${extra}" role="img" aria-label="示例商品配图"></div>`;
const productCard = (p) =>
  `<button class="product" data-product="${p.id}">${img(p)}<div class="product-body"><span class="tag">${p.category} · 示例商品</span><h3>${p.name}</h3><p class="muted">${p.desc}</p><span class="price"><small>¥</small>${formatFen(p.price)}</span></div></button>`;
const search = () =>
  `<label class="search">${icon("search")} <input id="search" placeholder="搜索商品名称" value="${esc(state.query)}" aria-label="搜索商品名称"></label>`;
function catalog() {
  let ps = products.filter(
    (p) =>
      (state.category === "全部" || p.category === state.category) &&
      p.name.includes(state.query),
  );
  return html`<main class="content">
    <div class="pagehead"><h1>选购商品</h1></div>${search()}
    <p><a href="../store-public-information.html">门店资质 ›</a></p>
    <div class="catalog">
      <aside class="categories">
        ${["全部", "日抛", "月抛", "护理用品"]
          .map(
            (c) =>
              `<button data-category="${c}" class="${c === state.category ? "active" : ""}">${c}</button>`,
          )
          .join("")}
      </aside>
      <div class="list">
        <div class="section" style="margin:0">
          <h2>${state.category}</h2>
          <small>${ps.length} 件商品</small>
        </div>
        ${ps.length
          ? ps
              .map(
                (p) =>
                  `<button class="row" data-product="${p.id}">${img(p)}<div><span class="tag">${p.category}</span><h3>${p.name}</h3><p class="muted">${p.desc}</p><span class="price"><small>¥</small>${formatFen(p.price)}</span></div></button>`,
              )
              .join("")
          : '<div class="empty">没有找到商品<br><small>试试其他名称或分类</small></div>'}
      </div>
    </div>
  </main>`;
}
function detail() {
  let p = state.product;
  return html`<main class="content detail">
    ${head("商品详情", "catalog")}${img(p, "bigimage")}
    <h1>${p.name}</h1>
    <p class="muted">${p.desc} · 示例商品</p>
    <div class="price"><small>¥</small>${formatFen(p.price)}</div>
    <div class="card">
      <h3>选择规格</h3>
      <p class="muted">
        ${p.category === "护理用品" ? "规格" : "度数"} · 按盒购买
      </p>
      <div>
        ${(p.category === "护理用品"
          ? ["标准装"]
          : ["0.00", "-1.00", "-2.00", "-3.00"]
        )
          .map(
            (v, i) =>
              `<button class="option ${state.power === v ? "selected" : ""}" data-power="${v}" ${i === 3 ? 'disabled title="该组合暂不可售"' : ""}>${v}${i === 3 ? " · 不可售" : ""}</button>`,
          )
          .join("")}
      </div>
      <p class="muted">仅展示示例规格；灰色组合不可选择。</p>
    </div>
    <div class="notice">
      请根据自己的情况选择合适的商品。购买前请阅读商品信息和使用说明。
    </div>
    <div class="bar">
      <button class="chip" data-page="cart">购物车 (${cartCount()})</button
      ><button class="primary" id="add" ${!state.power ? "disabled" : ""}>
        ${state.power ? "加入购物车" : "请先选择规格"}
      </button>
    </div>
  </main>`;
}
function cart() {
  return html`<main class="content">
    ${head("购物车")}${state.cart.length
      ? state.cart
          .map(
            (x, i) =>
              `<div class="card"><h3>${x.name}</h3><p class="muted">规格 ${x.power} · ${x.desc}</p><div class="bar"><span class="price">¥${formatFen(x.price)}</span><div><button data-minus="${i}">−</button> ${x.qty} <button data-plus="${i}">＋</button></div></div></div>`,
          )
          .join("")
      : '<div class="empty">购物车还是空的<br><button class="link" data-page="catalog">去选购 →</button></div>'}${state
      .cart.length
      ? `<div class="bar"><span>合计 <b class="price">¥${formatFen(state.cart.reduce((a, x) => a + x.price * x.qty, 0))}</b></span><button class="primary" data-page="checkout">去结算</button></div>`
      : ""}
  </main>`;
}
function checkout() {
  let total = state.cart.reduce((a, x) => a + x.price * x.qty, 0);
  return html`<main class="content">
    ${head("确认订单", "cart")}
    <div class="card">
      <h3>收货地址 <button class="link" data-page="address">修改 →</button></h3>
      <p style="white-space:pre-line">${esc(state.address)}</p>
    </div>
    <div class="card">
      <h3>商品清单</h3>
      ${state.cart
        .map(
          (x) =>
            `<p>${x.name} · ${x.power} × ${x.qty} <b>¥${formatFen(x.price * x.qty)}</b></p>`,
        )
        .join("")}
    </div>
    <div class="card">
      <p>商品合计 <b>¥${formatFen(total)}</b></p>
      <p>运费 <b>¥0</b> <span class="muted">（示例）</span></p>
    </div>
    <div class="notice">
      示例流程：提交后显示待付款。这里不会创建真实订单，也不会发起微信支付。
    </div>
    <div class="bar">
      <span>合计 <b class="price">¥${formatFen(total)}</b></span
      ><button class="primary" id="submit">提交示例订单</button>
    </div>
  </main>`;
}
function orders() {
  const filters = ["全部订单", "待付款", "待收货"];
  const filtered = state.orders.filter(
    (o) =>
      state.orderFilter === "全部订单" ||
      (state.orderFilter === "待付款" && o.status === "待付款") ||
      (state.orderFilter === "待收货" && o.status === "部分发货"),
  );
  return html`<main class="content">
    <div class="pagehead"><h1>我的订单</h1></div>
    <div class="chips">
      ${filters
        .map(
          (f) =>
            `<button class="chip ${f === state.orderFilter ? "active" : ""}" data-order-filter="${f}">${f}</button>`,
        )
        .join("")}
    </div>
    ${filtered.length
      ? filtered
          .map(
            (o) =>
              `<div class="card"><div class="bar" style="margin:0 0 12px"><b>订单 ${o.id}</b><span class="pill">${o.status}</span></div><p class="muted">示例订单 · 商品以订单快照为准</p><p>${o.status === "待付款" ? "应付" : "实付"} <b>¥${formatFen(o.total)}</b></p><button class="link" data-order="${o.id}">查看订单详情 →</button></div>`,
          )
          .join("")
      : '<div class="empty">这里还没有订单</div>'}
  </main>`;
}
function order() {
  let o = state.orders.find((o) => o.id === state.order);
  return html`<main class="content">
    ${head("订单详情", "orders")}
    <div class="card">
      <span class="pill">${o.status}</span>
      <h3 style="margin-top:14px">
        ${o.status === "待付款" ? "等待付款" : "包裹正在路上"}
      </h3>
      <p class="muted">订单号 ${o.id}</p>
    </div>
    ${o.status === "待付款"
      ? '<div class="notice">这是本地示例订单，未锁货、未付款，也不会发货。</div>'
      : `<div class="card"><h3>物流包裹 <span class="muted">共 2 个</span></h3>${[
          {
            n: "1",
            track: "SF100000001",
            goods: "柔雾棕 -1.00 · 1 盒",
            status: "运输中",
          },
          {
            n: "2",
            track: "SF100000002",
            goods: "柔雾棕 -2.00 · 2 盒",
            status: "已揽收",
          },
        ]
          .map(
            (p) =>
              `<div class="parcel"><strong>包裹 ${p.n} · ${p.status}</strong><p class="muted">${p.goods}</p><p>顺丰 ${p.track} <button class="link" data-copy="${p.track}">复制</button></p><p class="muted">批号：示例批次 ${p.n}</p></div>`,
          )
          .join("")}</div>`}
    <div class="card">
      <h3>订单信息</h3>
      <p>
        ${o.status === "待付款" ? "应付金额" : "实付金额"}
        ¥${formatFen(o.total)}（示例）
      </p>
      ${o.items
        ? o.items
            .map(
              (item) =>
                `<p>${item.name} · ${item.power} × ${item.qty} · ¥${formatFen(item.price * item.qty)}</p>`,
            )
            .join("")
        : ""}
      <p class="muted">收货信息仅为设计演示</p>
    </div>
  </main>`;
}
function profile() {
  return html`<main class="content">
    <div class="pagehead"><h1>我的</h1></div>
    <div class="card">
      <span class="pill">零售顾客</span>
      <h2>你好，顾客</h2>
      <p class="muted">在这里管理订单与账户资料</p>
    </div>
    ${[
      ["orders", "我的订单", "查看订单与物流"],
      ["address", "收货地址", "管理示例收货信息"],
      ["qualification", "门店 / 批发资格", "查看申请与证照"],
      ["credentials", "商品证照与经营信息", "查看资料说明"],
    ]
      .map(
        ([p, t, d]) =>
          `<button class="card row" data-page="${p}"><div><h3>${t}</h3><p class="muted">${d}</p></div><span style="margin-left:auto">›</span></button>`,
      )
      .join("")}
  </main>`;
}
function simple() {
  if (state.page === "address")
    return html`<main class="content">
      ${head("收货地址", "profile")}
      <div class="card">
        <p class="muted">示例地址，只保存在当前页面</p>
        <textarea class="field" id="address" rows="3">
${esc(state.address)}</textarea
        ><button class="primary wide" id="save-address">保存地址</button>
      </div>
    </main>`;
  if (state.page === "qualification")
    return html`<main class="content">
      ${head("门店 / 批发资格", "profile")}
      <div class="card">
        <h3>申请状态 <span class="pill">${state.qualification}</span></h3>
        <p class="muted">
          门店和批发客户需提交资料，审核通过后显示相应价格。此处仅演示操作，不上传文件。
        </p>
        <label
          >主体名称<input
            class="field"
            id="business"
            placeholder="填写示例主体名称" /></label
        ><button class="primary wide" id="apply">提交示例申请</button>
      </div>
    </main>`;
  return html`<main class="content">
    ${head("证照与经营信息", "profile")}
    <div class="card">
      <h3>商品与经营资料</h3>
      <p class="muted">
        正式商城将展示经过核验的适用资料。此原型没有真实证照或注册信息。
      </p>
    </div>
  </main>`;
}
function render() {
  app.innerHTML =
    (
      { catalog, detail, cart, checkout, orders, order, profile }[
        state.page
      ] || simple
    )() + nav();
  window.scrollTo(0, 0);
}
app.addEventListener("click", (e) => {
  let b = e.target.closest("button");
  if (!b) return;
  if (b.dataset.page) {
    state.page = b.dataset.page;
    render();
  } else if (b.dataset.category) {
    state.category = b.dataset.category;
    state.page = "catalog";
    render();
  } else if (b.dataset.product) {
    state.product = products.find((p) => p.id === +b.dataset.product);
    state.power = "";
    state.page = "detail";
    render();
  } else if (b.dataset.power) {
    state.power = b.dataset.power;
    render();
  } else if (b.id === "add") {
    let p = state.product,
      existing = state.cart.find(
        (x) => x.id === p.id && x.power === state.power,
      );
    existing
      ? existing.qty++
      : state.cart.push({ ...p, power: state.power, qty: 1 });
    render();
    toast("已加入购物车");
  } else if (b.dataset.plus !== undefined) {
    state.cart[+b.dataset.plus].qty++;
    render();
  } else if (b.dataset.minus !== undefined) {
    let i = +b.dataset.minus;
    if (--state.cart[i].qty === 0) state.cart.splice(i, 1);
    render();
  } else if (b.id === "submit") {
    if (!state.cart.length) return;
    state.orders.unshift({
      id: `CF-DEMO-${String(state.nextOrder++).padStart(3, "0")}`,
      status: "待付款",
      items: state.cart.map((item) => ({ ...item })),
      total: state.cart.reduce((a, x) => a + x.price * x.qty, 0),
    });
    state.cart = [];
    state.page = "orders";
    render();
  } else if (b.dataset.orderFilter) {
    state.orderFilter = b.dataset.orderFilter;
    render();
  } else if (b.dataset.order) {
    state.order = b.dataset.order;
    state.page = "order";
    render();
  } else if (b.dataset.copy) {
    if (navigator.clipboard)
      navigator.clipboard
        .writeText(b.dataset.copy)
        .then(() => toast("运单号已复制"))
        .catch(() => toast("请手动选择运单号复制"));
    else toast("请手动选择运单号复制");
  } else if (b.id === "save-address") {
    let v = document.querySelector("#address").value.trim();
    if (!v) return toast("请填写收货地址");
    state.address = v;
    state.page = "profile";
    render();
  } else if (b.id === "apply") {
    if (!document.querySelector("#business").value.trim())
      return toast("请填写主体名称");
    state.qualification = "待审核（示例）";
    render();
  } else if (b.dataset.toast) toast(b.dataset.toast);
});
// Keep the actual input node mounted while composing Chinese text.
function updateSearch(input) {
  state.query = input.value;
  if (state.page === "catalog") {
    const temporary = document.createElement("div");
    temporary.innerHTML = catalog();
    document
      .querySelector(".list")
      .replaceWith(temporary.querySelector(".list"));
  }
}
app.addEventListener("compositionend", (e) => {
  if (e.target.id === "search") updateSearch(e.target);
});
app.addEventListener("input", (e) => {
  if (e.target.id === "search" && !e.isComposing) updateSearch(e.target);
});
function toast(t) {
  document.querySelector(".toast")?.remove();
  let n = document.createElement("div");
  n.className = "toast";
  n.textContent = t;
  document.body.appendChild(n);
  setTimeout(() => n.remove(), 2200);
}
render();
