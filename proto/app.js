const html = (parts, ...values) =>
  parts.reduce((result, part, i) => result + part + (values[i] ?? ""), "");
const app = document.querySelector("#app"),
  roles = ["零售", "门店", "批发"];
const customerOnly = location.pathname.endsWith("customer.html");
if (customerOnly) document.body.classList.add("customer-only");
let goods = structuredClone(samples),
  view = customerOnly ? "preview" : "list",
  editId = "",
  category = "全部",
  search = "",
  status = "全部",
  role = 0,
  selected = "",
  choices = {},
  message = "",
  quantities = {};
if (customerOnly) {
  role = checkoutRole();
  quantities = checkoutQuantities();
  view = checkoutRestoreView();
}
const esc = (s) =>
  String(s ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
const get = (id) => goods.find((p) => p.id === id),
  money = (n) => (n == null ? "未设置" : `¥${Number(n).toFixed(2)}`),
  availableStock = (s) => (customerOnly ? currentStock(s) : s.stock),
  stock = (s) =>
    availableStock(s) === null
      ? "库存待查"
      : availableStock(s) === 0
        ? "确认缺货"
        : `${availableStock(s)} 盒`;
function skuIssues(p, s) {
  return [
    ...(!p.name.trim() ? [`${s.id}：缺少商城名称`] : []),
    ...(p.requiresCertificate !== false && !p.certificate.trim()
      ? [`${s.id}：缺少适用证照资料`]
      : []),
    ...(s.problem ? [`${s.id}：${s.problem}`] : []),
    ...p.dims.flatMap((d, i) => (s.values[i] ? [] : [`${s.id}：缺少${d}`])),
  ];
}
const issues = (p) => p.skus.flatMap((s) => skuIssues(p, s));
const gaps = (p) =>
  p.skus.flatMap((s) =>
    s.prices.flatMap((v, i) =>
      v == null ? [`${s.id}：缺少${roles[i]}价`] : [],
    ),
  );
const tile = (p) =>
  html`<div class="tile product-${p.id}" aria-hidden="true"></div>`;
function layout(content) {
  return html`<div class="shell">
    <aside class="sidebar">
      <div class="brand">CocoFlash<small>可可闪电</small></div>
      <div class="nav"><span>▦　商品管理</span></div>
    </aside>
    <main class="main">
      <div class="top">
        <span
          >商品管理 /
          ${view === "list" ? "商品列表" : view === "edit" ? "编辑商品" : "顾客预览"}</span
        ><span class="badge">本地演示 · 数据仅供原型使用</span>
      </div>
      <div class="content">${content}</div>
    </main>
  </div>`;
}
function list() {
  let ps = goods.filter(
    (p) =>
      (!search ||
        [p.name, p.id, ...p.skus.map((s) => s.id)].some((x) =>
          x.toLowerCase().includes(search.toLowerCase()),
        )) &&
      (category === "全部" || p.category === category) &&
      (status === "全部" ||
        (status === "已上架"
          ? p.published
          : status === "待完善"
            ? issues(p).length || gaps(p).length
            : !p.published)),
  );
  return layout(
    html`<div class="heading">
        <div>
          <div class="muted">商品管理</div>
          <h1>商品列表</h1>
          <div class="muted">维护商城展示、价格与上架状态</div>
        </div>
        <div class="row">
          <a class="link" href="operations/index.html">分类、资料与同步记录</a
          ><button class="primary" data-action="preview">查看顾客预览 →</button>
        </div>
      </div>
      <div class="card">
        <div class="tabs">
          ${["全部", "待完善", "已上架", "已下架"].map((x) => html`<button data-status="${x}" class="${status === x ? "active" : ""}">${x}</button>`).join("")}
        </div>
        <div class="toolbar">
          <input
            type="search"
            id="search"
            placeholder="搜索商品名称或货品编号"
            value="${esc(search)}"
            aria-label="搜索商品"
          /><select id="category" aria-label="商品分类">
            ${["全部", "日抛", "月抛", "配件"].map((x) => html`<option ${x === category ? "selected" : ""}>${x}</option>`).join("")}</select
          ><button data-action="reset">重置</button
          ><span class="muted"
            >${ps.length} 款商品 · ${ps.reduce((n, p) => n + p.skus.length, 0)}
            个货品</span
          >
        </div>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>商品</th>
                <th>商城分类</th>
                <th>零售价</th>
                <th>库存状态</th>
                <th>发布状态</th>
                <th>资料提示</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              ${ps
                .map(
                  (p) =>
                    html`<tr>
                      <td>
                        <div class="product">
                          ${tile(p)}
                          <div>
                            <b>${esc(p.name)}</b>
                            <div class="sub">
                              ${p.skus.length} 个货品 · ${p.id} 系列
                            </div>
                          </div>
                        </div>
                      </td>
                      <td>${p.category}</td>
                      <td>
                        ${p.skus[0].prices[0] == null ? "未设置" : money(p.skus[0].prices[0]) + " 起"}
                      </td>
                      <td>
                        ${p.skus.every((s) => s.stock === null) ? "库存待查" : p.skus.some((s) => s.stock === null) ? "部分库存待查" : p.skus.every((s) => s.stock === 0) ? "确认售罄" : "有库存"}
                      </td>
                      <td>
                        <span class="pill ${p.published ? "" : "warn"}"
                          >${p.published ? "已上架" : "未上架"}</span
                        >
                      </td>
                      <td>
                        ${issues(p).length || gaps(p).length ? html`<span class="danger">${issues(p).length + gaps(p).length} 项待检查</span>` : "资料已填写"}
                      </td>
                      <td>
                        <button class="link" data-edit="${p.id}">编辑</button
                        ><button class="link" data-publish="${p.id}">
                          ${p.published ? "下架" : "上架检查"}
                        </button>
                      </td>
                    </tr>`,
                )
                .join("")}
            </tbody>
          </table>
          ${ps.length ? "" : '<div class="empty">没有找到商品，请调整搜索条件</div>'}
        </div>
      </div>`,
  );
}
function edit() {
  let p = get(editId);
  return layout(
    html`<div class="heading">
        <div>
          <button class="link" data-action="back">← 返回商品列表</button>
          <h1>编辑商品</h1>
          <div class="muted">商城资料可编辑，吉客云原始货品与库存只读</div>
        </div>
        <div class="row">
          <a class="link" href="operations/index.html">运营资料与记录示例</a
          ><button data-action="preview">顾客预览</button
          ><button class="primary" data-action="save">保存修改</button>
        </div>
      </div>
      <div class="stack">
        <section class="card">
          <h2>基本信息</h2>
          <div class="grid">
            <label class="field"
              >商城展示名称<input id="name" value="${esc(p.name)}" /></label
            ><label class="field"
              >商城分类<select id="editCategory">
                ${["日抛", "月抛", "配件"].map((c) => html`<option ${c === p.category ? "selected" : ""}>${c}</option>`).join("")}
              </select></label
            >
          </div>
          <label class="field"
            >商品说明<input
              id="description"
              value="${esc(p.description)}" /></label
          ><label class="field"
            >适用资料 / 证照占位（仅本地演示）<input
              id="certificate"
              value="${esc(p.certificate)}"
              placeholder="请填写已核验资料"
          /></label>
        </section>
        <section class="card">
          <h2>货品与价格</h2>
          <div class="notice">
            货品编号、规格和库存来自吉客云，本页面仅供查看。库存待查不等于缺货。
          </div>
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>货品编号 / 原始规格（只读）</th>
                  <th>ERP 库存（只读）</th>
                  ${roles.map((r) => html`<th>${r}价 / 盒</th>`).join("")}
                </tr>
              </thead>
              <tbody>
                ${p.skus
                  .map(
                    (s, i) =>
                      html`<tr>
                        <td>
                          <b>${s.id}</b>
                          <div class="sub">
                            ${p.dims.map((d, j) => `${d}：${esc(s.values[j] || "缺失")}`).join(" · ")}
                          </div>
                        </td>
                        <td>${stock(s)}</td>
                        ${s.prices.map((v, j) => html`<td><input class="price" type="number" min="0" step="0.01" aria-label="${s.id} ${roles[j]}价" data-price="${i},${j}" value="${v ?? ""}" /></td>`).join("")}
                      </tr>`,
                  )
                  .join("")}
              </tbody>
            </table>
          </div>
        </section>
        <section class="card">
          <h2>发布检查</h2>
          <div
            class="notice ${issues(p).length || gaps(p).length ? "issue" : ""}"
          >
            ${[...issues(p), ...gaps(p)].map(esc).join("<br>") || "演示资料与三种价格已填写。正式发布仍需核验。"}<br />缺少某身份价格仅影响该身份购买；缺少必需资料或规格的货品不能选购；其他符合条件的货品不受影响。
          </div>
          <div class="foot-actions">
            <button data-publish="${p.id}">
              ${p.published ? "下架商品" : "检查并上架"}
            </button>
          </div>
        </section>
        ${message ? html`<div class="notice" role="status">${esc(message)}</div>` : ""}
      </div>`,
  );
}
function displaySkuPrice(sku) {
  if (!sku) return null;
  if (!customerOnly) return sku.prices[role];
  const fen = currentPrice(sku);
  return fen == null ? null : fen / 100;
}
function preview() {
  let ps = goods.filter(
    (p) =>
      p.published &&
      (category === "全部" || p.category === category) &&
      p.name.includes(search),
  );
  const customer = html`<div class="heading">
      <div>
        <button class="link" data-action="back">← 返回商品列表</button>
        <h1>顾客页面预览</h1>
        <div class="muted">
          仅工作人员预览可切换身份；顾客页面不会出现此切换
        </div>
      </div>
      <label
        >预览身份
        <select id="role">
          ${roles.map((r, i) => html`<option value="${i}" ${role === i ? "selected" : ""}>${r}</option>`).join("")}
        </select></label
      >
    </div>
    <div class="phone-wrap">
      <div class="phone">
        <div class="phone-header">
          <h2>CocoFlash <span class="badge">可可闪电</span></h2>
          <input
            id="shopSearch"
            type="search"
            value="${esc(search)}"
            placeholder="搜索商品"
            aria-label="搜索商品"
          />
        </div>
        <div class="shop">
          <nav class="categories" aria-label="商品分类">
            ${["全部", "日抛", "月抛", "配件"].map((c) => html`<button data-shop-category="${c}" class="${c === category ? "active" : ""}">${c}</button>`).join("")}
          </nav>
          <div class="goods">
            <h3>${category === "全部" ? "全部商品" : category}</h3>
            ${
              ps
                .map(
                  (p) =>
                    html`<div class="item">
                      ${tile(p)}
                      <div class="item-body">
                        <b>${esc(p.name)}</b>
                        <div class="sub">${esc(p.description)}</div>
                        <div
                          class="row"
                          style="margin-top:12px;justify-content:space-between"
                        >
                          <span class="money"
                            >${p.skus.every((s) => skuIssues(p, s).length) ? "资料待完善" : money(displaySkuPrice(p.skus.find((s) => !skuIssues(p, s).length && displaySkuPrice(s) != null)))}</span
                          ><button data-select="${p.id}">选规格</button>
                        </div>
                      </div>
                    </div>`,
                )
                .join("") || '<div class="empty">暂无商品</div>'
            }
          </div>
        </div>
        <div class="phone-bottom">
          已选 ${Object.values(quantities).reduce((a, b) => a + b, 0)} 盒
          ${customerOnly ? html`<button class="primary cart-entry" data-action="open-cart">查看购物车</button>` : '<span class="muted">· 本地选货预览</span>'}
        </div>
      </div>
    </div>
    ${selected ? modal() : ""}`;
  if (customerOnly)
    return customer.replace(
      /<div class="heading">[\s\S]*?<div class="phone-wrap">/,
      '<div class="phone-wrap">',
    );
  return layout(customer);
}
function possible(p, i, v) {
  return p.skus.some(
    (s) =>
      s.values[i] === v &&
      Object.entries(choices).every(([j, x]) => +j === i || s.values[j] === x),
  );
}
function modal() {
  let p = get(selected),
    matches = p.skus.filter((s) =>
      p.dims.every((d, i) => choices[i] === s.values[i]),
    ),
    s = matches.length === 1 ? matches[0] : null;
  const blockers = s
    ? [
        ...skuIssues(p, s),
        ...(availableStock(s) === null
          ? ["库存待查"]
          : availableStock(s) === 0
            ? ["确认缺货"]
            : []),
        ...(s.prices[role] == null ? [`${roles[role]}价未设置`] : []),
      ]
    : [];
  return html`<div class="overlay">
    <section
      class="modal"
      data-product="${p.id}"
      role="dialog"
      aria-modal="true"
      aria-label="选择商品规格"
    >
      <div class="modal-head">
        <div>
          <h2>${esc(p.name)}</h2>
          <div class="sku-line">
            ${s ? `${s.id} · ${stock(s)} · ${money(displaySkuPrice(s))}` : "请选择规格"}
          </div>
        </div>
        <button data-action="close" aria-label="关闭">✕</button>
      </div>
      ${p.requiresCertificate === false
        ? '<div class="registration"><b>商品资料</b><div class="sub">该配件无需注册证</div></div>'
        : html`<div class="registration">
            <b>商品注册资料</b>
            <div class="sub">注册证号：${esc(p.registration?.number || "暂未提供")}</div>
            ${p.registration?.documentUrl
              ? html`<a class="registration-link" href="${esc(p.registration.documentUrl)}" target="_blank" rel="noopener">查看注册资料</a>`
              : '<div class="sub">资料暂不可查看</div>'}
            <div class="sub">仅本地测试资料</div>
          </div>`}
      ${p.dims
        .map(
          (d, i) =>
            html`<div class="field">
              <b>${d}</b>
              <div>
                ${
                  [...new Set(p.skus.map((item) => item.values[i]))].filter(
                    Boolean,
                  ).length === 1
                    ? html`<span class="fixed-value"
                        >${esc(p.skus.find((item) => item.values[i])?.values[i])}</span
                      >`
                    : [...new Set(p.skus.map((s) => s.values[i]))]
                        .filter(Boolean)
                        .map(
                          (v) =>
                            html`<button
                              class="option ${choices[i] === v ? "selected" : ""}"
                              data-choice="${i}"
                              data-value="${esc(v)}"
                              ${possible(p, i, v) ? "" : "disabled"}
                              aria-pressed="${choices[i] === v}"
                            >
                              ${esc(v)}
                            </button>`,
                        )
                        .join("")
                }
              </div>
            </div>`,
        )
        .join("")}
      <div class="notice ${s && blockers.length ? "issue" : ""}">
        ${!s ? "请选择完整的真实货品组合" : blockers.join("；") || "该货品可用于本地选货预览"}
      </div>
      <div class="foot-actions">
        <label
          >盒数
          <input
            id="qty"
            type="number"
            value="1"
            min="1"
            step="1"
            style="width:70px" /></label
        ><button
          class="primary"
          data-action="add"
          ${!s || blockers.length ? "disabled" : ""}
        >
          确认选货
        </button>
      </div>
      <div class="sub">本原型不提交订单，也不占用库存。</div>
    </section>
  </div>`;
}
function render() {
  if (customerOnly && ["cart", "checkout", "lock"].includes(view)) {
    app.innerHTML = renderCheckoutView(view);
    return;
  }
  app.innerHTML =
    view === "list" ? list() : view === "edit" ? edit() : preview();
}
function save() {
  let p = get(editId);
  const invalid = [...document.querySelectorAll("[data-price]")].find(
    (el) =>
      el.validity.badInput ||
      (el.value !== "" &&
        (!/^\d+(?:\.\d{1,2})?$/.test(el.value) || Number(el.value) <= 0)),
  );
  if (invalid) {
    message = `${invalid.getAttribute("aria-label")}：请输入大于零、最多两位小数的价格，或留空表示未设置`;
    let notice = document.querySelector("#saveError");
    if (!notice) {
      notice = document.createElement("div");
      notice.id = "saveError";
      notice.setAttribute("role", "alert");
      invalid.closest("section").prepend(notice);
    }
    notice.textContent = message;
    notice.className = "notice issue";
    invalid.focus();
    return false;
  }
  p.name = document.querySelector("#name").value.trim();
  p.category = document.querySelector("#editCategory").value;
  p.description = document.querySelector("#description").value.trim();
  p.certificate = document.querySelector("#certificate").value.trim();
  document.querySelectorAll("[data-price]").forEach((el) => {
    let [i, j] = el.dataset.price.split(",").map(Number);
    p.skus[i].prices[j] = el.value === "" ? null : Number(el.value);
  });
  message = "已保存到本次本地演示";
  return true;
}
app.addEventListener("click", (e) => {
  let b = e.target.closest("button");
  if (!b) return;
  if (customerOnly && handleCheckoutClick(b)) return;
  if (b.dataset.status) {
    status = b.dataset.status;
    render();
    return;
  }
  if (b.dataset.edit) {
    editId = b.dataset.edit;
    message = "";
    view = "edit";
    render();
    return;
  }
  if (b.dataset.publish) {
    if (view === "edit" && !save()) return;
    let p = get(b.dataset.publish);
    if (p.published) {
      p.published = false;
      message = "商品已下架（本地演示）";
    } else if (
      !p.name ||
      p.skus.every(
        (s) => skuIssues(p, s).length || s.prices.every((v) => v == null),
      )
    ) {
      message =
        "暂不能上架：" +
        [
          ...(!p.name ? ["缺少商城名称"] : []),
          ...issues(p),
          ...p.skus
            .filter((s) => s.prices.every((v) => v == null))
            .map((s) => `${s.id}：三种身份价格均未设置`),
        ].join("；");
      if (view === "list") {
        editId = p.id;
        view = "edit";
      }
    } else {
      p.published = true;
      message = "已上架（本地演示）；缺价身份仍不可选购";
    }
    render();
    return;
  }
  if (b.dataset.shopCategory) {
    category = b.dataset.shopCategory;
    render();
    return;
  }
  if (b.dataset.select) {
    selected = b.dataset.select;
    let p = get(selected);
    choices = {};
    p.dims.forEach((d, i) => {
      let vals = [...new Set(p.skus.map((s) => s.values[i]))];
      if (vals.length === 1) choices[i] = vals[0];
    });
    render();
    document.querySelector("[data-action=close]").focus();
    return;
  }
  if (b.dataset.choice !== undefined) {
    if (choices[b.dataset.choice] === b.dataset.value)
      delete choices[b.dataset.choice];
    else choices[b.dataset.choice] = b.dataset.value;
    render();
    document
      .querySelector(
        `[data-choice="${b.dataset.choice}"][data-value="${b.dataset.value}"]`,
      )
      ?.focus();
    return;
  }
  switch (b.dataset.action) {
    case "back":
      view = "list";
      category = "全部";
      search = "";
      message = "";
      break;
    case "preview":
      if (view === "edit" && !save()) return;
      view = "preview";
      category = "全部";
      search = "";
      break;
    case "reset":
      search = "";
      category = "全部";
      status = "全部";
      break;
    case "save":
      if (!save()) return;
      break;
    case "close":
      selected = "";
      break;
    case "add": {
      let p = get(selected),
        s = p.skus.find((s) =>
          p.dims.every((d, i) => s.values[i] === choices[i]),
        );
      let n = Number(document.querySelector("#qty").value);
      if (
        !s ||
        skuIssues(p, s).length ||
        availableStock(s) == null ||
        availableStock(s) <= 0 ||
        s.prices[role] == null
      ) {
        message = "商品资料或价格不可用";
        render();
        return;
      }
      if (!Number.isInteger(n) || n < 1 || n > availableStock(s)) {
        alert(`请输入 1 到 ${s.stock} 之间的整数盒数`);
        return;
      }
      if ((quantities[s.id] || 0) + n > availableStock(s)) {
        alert(`已选盒数加本次盒数不能超过 ${availableStock(s)} 盒`);
        return;
      }
      quantities[s.id] = (quantities[s.id] || 0) + n;
      if (customerOnly) checkoutAdd(s, n);
      selected = "";
      break;
    }
  }
  const returnTo =
    b.dataset.action === "close" || b.dataset.action === "add"
      ? selected || b.closest(".modal")?.dataset.product
      : null;
  render();
  if (returnTo) document.querySelector(`[data-select="${returnTo}"]`)?.focus();
});
app.addEventListener("change", (e) => {
  if (customerOnly && handleCheckoutChange(e.target)) return;
  if (e.target.id === "category") {
    category = e.target.value;
    render();
  }
  if (e.target.id === "role") {
    role = +e.target.value;
    render();
  }
});
app.addEventListener("input", (e) => {
  if (e.target.id === "search" || e.target.id === "shopSearch") {
    let id = e.target.id,
      pos = e.target.selectionStart;
    search = e.target.value;
    render();
    let el = document.getElementById(id);
    el.focus();
    el.setSelectionRange(pos, pos);
  }
});
render();

document.addEventListener("keydown", (event) => {
  const dialog = document.querySelector('[role="dialog"]');
  if (!dialog) return;
  if (event.key === "Escape") {
    const id = selected;
    selected = "";
    render();
    document.querySelector(`[data-select="${id}"]`)?.focus();
  } else if (event.key === "Tab") {
    const controls = [
      ...dialog.querySelectorAll("button:not(:disabled), input:not(:disabled)"),
    ];
    const first = controls[0],
      last = controls[controls.length - 1];
    if (!dialog.contains(document.activeElement)) {
      event.preventDefault();
      (event.shiftKey ? last : first).focus();
    } else if (event.shiftKey && document.activeElement === first) {
      event.preventDefault();
      last.focus();
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault();
      first.focus();
    }
  }
});

document.addEventListener("pointerdown", (event) => {
  const dialog = document.querySelector('[role="dialog"]');
  if (
    dialog &&
    dialog.contains(event.target) &&
    !event.target.closest("button, input, select, textarea, a, label")
  ) {
    event.preventDefault();
    if (!dialog.contains(document.activeElement)) {
      dialog
        .querySelector("button:not(:disabled), input:not(:disabled)")
        ?.focus();
    }
  }
});
