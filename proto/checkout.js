// Local-only shopping and checkout simulation. No network, payment or ERP calls.
const CHECKOUT_KEY = "cocoflash-checkout-demo-v1";
const SCENARIO_KEY = "cocoflash-test-scenario-v1";
const DEFAULT_FREIGHT_FEN = 800;
const WHOLESALE_MINIMUM = 10;
const LOCK_DURATION = 15 * 60 * 1000;

function testScenario() {
  try {
    return JSON.parse(localStorage.getItem(SCENARIO_KEY)) || {};
  } catch {
    return {};
  }
}
function loadCheckout() {
  try {
    return JSON.parse(sessionStorage.getItem(CHECKOUT_KEY)) || {};
  } catch {
    return {};
  }
}
let checkoutState = loadCheckout();
if (!checkoutState.account) {
  checkoutState = {
    account: testScenario().account || "retail",
    lines: {},
    page: "preview",
  };
}
function persistCheckout() {
  sessionStorage.setItem(CHECKOUT_KEY, JSON.stringify(checkoutState));
}
// Capture the buyer as soon as the customer session starts, before any cart action.
persistCheckout();
function currentFreightFen() {
  const value = testScenario().freightFen;
  return Number.isSafeInteger(value) && value >= 0 && value <= 2147483647
    ? value
    : DEFAULT_FREIGHT_FEN;
}
function checkoutRole() {
  return { retail: 0, optical: 1, wholesale: 2 }[checkoutState.account] ?? 0;
}
function checkoutQuantities() {
  return Object.fromEntries(
    Object.entries(checkoutState.lines).map(([id, line]) => [id, line.boxes]),
  );
}
function checkoutRestoreView() {
  return ["cart", "checkout", "lock"].includes(checkoutState.page)
    ? checkoutState.page
    : "preview";
}
function fenFromYuan(value) {
  if (value == null) return null;
  const [whole, decimals = ""] = String(value).split(".");
  return Number(whole) * 100 + Number(decimals.padEnd(2, "0"));
}
function showFen(fen) {
  return `¥${(fen / 100).toFixed(2)}`;
}
function findSku(id) {
  for (const product of goods) {
    const sku = product.skus.find((item) => item.id === id);
    if (sku) return { product, sku };
  }
  return null;
}
function currentPrice(sku) {
  const amount = fenFromYuan(sku.prices[role]);
  return amount == null
    ? null
    : amount + (testScenario().priceChange && sku.id === "TEST-E01" ? 500 : 0);
}
function currentStock(sku) {
  const scenario = testScenario();
  if (sku.id === "TEST-E01" && scenario.inventory === "unknown") return null;
  if (sku.id === "TEST-E01" && scenario.inventory === "zero") return 0;
  return sku.stock;
}
function checkoutAdd(sku, boxes) {
  const old = checkoutState.lines[sku.id];
  checkoutState.lines[sku.id] = {
    boxes: (old?.boxes || 0) + boxes,
    unitFen: old?.unitFen ?? currentPrice(sku),
  };
  persistCheckout();
}
function cartLines() {
  return Object.entries(checkoutState.lines).map(([id, line]) => {
    const found = findSku(id);
    if (!found) return { id, line, problem: "货品资料待查" };
    const { product, sku } = found;
    const available = currentStock(sku);
    const price = currentPrice(sku);
    let problem = "";
    if (!product.published || skuIssues(product, sku).length)
      problem = "商品资料或上架状态已变化";
    else if (available === null) problem = "库存待查，暂不能提交";
    else if (available < line.boxes)
      problem = `库存不足，缺 ${line.boxes - available} 盒`;
    else if (price == null) problem = "当前身份价格未设置";
    return { id, line, product, sku, available, price, problem };
  });
}
function cartTotals(lines, freightFen = currentFreightFen()) {
  const boxes = lines.reduce((sum, item) => sum + item.line.boxes, 0);
  const goodsFen = lines.reduce(
    (sum, item) => sum + item.line.boxes * (item.line.unitFen ?? 0),
    0,
  );
  return { boxes, goodsFen, totalFen: goodsFen + freightFen };
}
function priceChanges(lines) {
  return lines.filter(
    (item) => item.price != null && item.price !== item.line.unitFen,
  );
}
function cartProblem(lines) {
  if (!lines.length) return "请先选择商品";
  const bad = lines.find((item) => item.problem);
  if (bad) return `${bad.id}：${bad.problem}`;
  const totals = cartTotals(lines);
  if (checkoutState.account === "wholesale" && totals.boxes < WHOLESALE_MINIMUM)
    return `还差 ${WHOLESALE_MINIMUM - totals.boxes} 盒才能提交`;
  return "";
}
function lineMarkup(item, editable) {
  const { product, sku, line } = item;
  return html`<article class="cart-line" data-cart-line="${esc(item.id)}">
    ${product ? tile(product) : ""}
    <div class="cart-line-body">
      <b>${esc(product?.name || item.id)}</b>
      <div class="sub">${sku ? esc(sku.values.join(" · ")) : esc(item.id)}</div>
      <div class="line-price">
        ${line.unitFen == null ? "价格待查" : showFen(line.unitFen)}
        <span class="sub">/ 盒</span>
      </div>
      ${item.problem ? html`<div class="line-error">${esc(item.problem)}</div>` : ""}
      ${
        editable
          ? html`<div class="quantity">
              <button
                data-cart-minus="${esc(item.id)}"
                aria-label="减少 ${esc(item.id)} 盒数"
              >
                −</button
              ><label
                ><span class="sr-only">${esc(item.id)} 盒数</span
                ><input
                  inputmode="numeric"
                  type="number"
                  min="1"
                  step="1"
                  data-cart-quantity="${esc(item.id)}"
                  value="${line.boxes}" /></label
              ><button
                data-cart-plus="${esc(item.id)}"
                aria-label="增加 ${esc(item.id)} 盒数"
              >
                ＋</button
              ><button class="remove-line" data-cart-remove="${esc(item.id)}">
                移除
              </button>
            </div>`
          : html`<div class="sub">
              ${line.boxes} 盒 · ${showFen(line.boxes * (line.unitFen ?? 0))}
            </div>`
      }
    </div>
  </article>`;
}
function phoneFrame(title, back, content, footer = "") {
  return html`<main class="checkout-phone">
    <header class="checkout-header">
      <button
        class="back-button"
        data-checkout-action="${back}"
        aria-label="返回"
      >
        ‹
      </button>
      <h1>${title}</h1>
      <span></span>
    </header>
    <div class="simulation-label">本地模拟 · 不会付款或真实锁货</div>
    <div class="checkout-scroll">${content}</div>
    ${footer}
  </main>`;
}
function renderCart() {
  const lines = cartLines();
  const totals = cartTotals(lines);
  const problem = cartProblem(lines);
  return phoneFrame(
    "购物车",
    "shop",
    html`<div class="cart-caption">
        <span class="cart-count">已选 ${totals.boxes} 盒</span>
        <span>按盒购买</span>
      </div>
      ${lines.length ? lines.map((line) => lineMarkup(line, true)).join("") : '<div class="checkout-empty">还没有选择商品<br><button data-checkout-action="shop">去选商品</button></div>'}
      <div class="cart-hint">
        ${problem ? esc(problem) : "结算前会再次核对价格与库存"}
      </div>`,
    html`<div class="checkout-bar">
      <div>
        <span class="sub">商品小计</span
        ><strong>${showFen(totals.goodsFen)}</strong>
      </div>
      <button
        class="primary"
        data-checkout-action="checkout"
        ${!lines.length ? "disabled" : ""}
      >
        去结算
      </button>
    </div>`,
  );
}
function renderConfirm() {
  const lines = cartLines();
  const quotedFreight = checkoutState.quoteFreightFen ?? currentFreightFen();
  const totals = cartTotals(lines, quotedFreight);
  const problem = cartProblem(lines);
  const changes = priceChanges(lines);
  const freightChanged = currentFreightFen() !== quotedFreight;
  const pending = !!checkoutState.order;
  const accountName = {
    retail: "零售顾客",
    optical: "测试眼镜店",
    wholesale: "测试批发商",
  }[checkoutState.account];
  const changeDetails = changes
    .map(
      (item) =>
        html`<div>
          ${esc(item.product.name)} ${esc(item.sku.values.join(" · "))}：
          ${showFen(item.line.unitFen)} → ${showFen(item.price)}
        </div>`,
    )
    .join("");
  const changeNotice = changes.length
    ? html`<div class="checkout-warning" role="alert">
        商品价格已变化，请核对后重新确认。${changeDetails}
        <button data-checkout-action="accept-prices">接受新价格并重算</button>
      </div>`
    : "";
  const freightNotice = freightChanged
    ? html`<div class="checkout-warning" role="alert">
        测试运费已变化：${showFen(quotedFreight)} →
        ${showFen(currentFreightFen())}，请重新确认。
        <button data-checkout-action="accept-freight">接受新运费并重算</button>
      </div>`
    : "";
  const problemNotice = problem
    ? html`<div class="checkout-warning" role="alert">${esc(problem)}</div>`
    : "";
  const pendingNotice = pending
    ? html`<div class="checkout-warning">
        已有模拟请求 ${esc(checkoutState.order.id)} 尚未结束。
        <button data-checkout-action="existing-order">查看原请求</button>
      </div>`
    : "";
  return phoneFrame(
    "确认订单",
    "cart",
    html`<div class="address-card">
        <div class="section-kicker">收货地址 · 本地示例</div>
        <b>测试收件人　138****0000</b>
        <div class="sub">测试省测试市示例路 1 号</div>
      </div>
      <div class="checkout-group">
        <div class="section-kicker">购买主体</div>
        <b>${accountName}</b>
        <div class="sub">
          ${checkoutState.account === "retail" ? "自用零售" : "已通过审核的模拟账号"}
        </div>
      </div>
      <div class="checkout-group">
        <div class="section-title">商品明细</div>
        ${lines.map((line) => lineMarkup(line, false)).join("")}
      </div>
      <div class="checkout-group totals">
        <div><span>商品金额</span><b>${showFen(totals.goodsFen)}</b></div>
        <div><span>测试运费</span><b>${showFen(quotedFreight)}</b></div>
        <div><span>合计</span><strong>${showFen(totals.totalFen)}</strong></div>
      </div>
      ${changeNotice}${freightNotice}${problemNotice}${pendingNotice}`,
    html`<div class="checkout-bar">
      <div>
        <span class="sub">应付</span
        ><strong>${showFen(totals.totalFen)}</strong>
      </div>
      <button
        class="primary"
        data-checkout-action="submit"
        ${problem || changes.length || freightChanged || pending ? "disabled" : ""}
      >
        提交并模拟留货
      </button>
    </div>`,
  );
}
function renderLock() {
  const order = checkoutState.order;
  if (!order)
    return phoneFrame(
      "留货结果",
      "cart",
      '<div class="checkout-empty">没有模拟订单</div>',
    );
  const expired = order.deadline && Date.now() >= order.deadline;
  const remaining = Math.max(
    0,
    Math.ceil(((order.deadline || 0) - Date.now()) / 1000),
  );
  const time = `${String(Math.floor(remaining / 60)).padStart(2, "0")}:${String(remaining % 60).padStart(2, "0")}`;
  let title =
    order.status === "unknown"
      ? "正在确认库存"
      : order.status === "shortage"
        ? "未能留货"
        : expired
          ? "模拟付款时间已到"
          : "模拟留货已确认";
  let text =
    order.status === "unknown"
      ? "结果还未确认，请使用原请求号再次查询。当前不能付款。"
      : order.status === "shortage"
        ? "模拟库存不足，未开放付款；购物车里的选择仍然保留。"
        : expired
          ? "付款入口已关闭。实际查款和释放需要由真实系统确认；本页不会模拟完成。"
          : "仅表示本地模拟整单留货成功，不代表真实仓库已留货。";
  let resultAction = html`<button data-checkout-action="cart">
    返回购物车
  </button>`;
  if (order.status === "unknown")
    resultAction = html`<button class="primary" data-checkout-action="retry">
      用原号再查
    </button>`;
  else if (order.status === "shortage")
    resultAction = html`<button data-checkout-action="adjust">
      调整商品
    </button>`;
  else if (order.status === "locked" && !expired)
    resultAction = html`<button
      class="primary"
      data-checkout-action="payment-demo"
    >
      查看支付说明
    </button>`;
  return phoneFrame(
    "留货结果",
    "cart",
    html`<div class="result-card">
        <div class="result-icon">
          ${order.status === "locked" && !expired ? "✓" : "···"}
        </div>
        <h2>${title}</h2>
        <p>${text}</p>
        ${
          order.status === "locked" && !expired
            ? html`<div class="countdown">${time}</div>
                <div class="sub">从确认留货起算 15 分钟，刷新不会重置</div>`
            : ""
        }
      </div>
      <div class="checkout-group result-details">
        <div><span>模拟请求号</span><b>${esc(order.id)}</b></div>
        <div><span>模拟应付</span><b>${showFen(order.totalFen)}</b></div>
        ${order.status === "shortage" ? html`<div class="line-error">${esc(order.reason)}</div>` : ""}
      </div>`,
    html`<div class="checkout-bar">
      <span class="sub"
        >${order.status === "locked" && !expired ? "仅本地演示，未接入微信支付" : "没有真实付款或库存操作"}</span
      >${resultAction}
    </div>`,
  );
}
function renderCheckoutView(page) {
  return page === "cart"
    ? renderCart()
    : page === "checkout"
      ? renderConfirm()
      : renderLock();
}
function setPage(page) {
  if (page === "checkout" && view !== "checkout") {
    checkoutState.quoteFreightFen = currentFreightFen();
  }
  view = page;
  checkoutState.page = page;
  persistCheckout();
  render();
}
function simulateLock() {
  const order = checkoutState.order;
  if (!order || order.status === "locked") return;
  const mode = testScenario().lockMode || "locked";
  if (mode === "unknown") {
    order.status = "unknown";
  } else if (mode === "shortage") {
    order.status = "shortage";
    order.reason = `模拟 ${order.skuIds[1] || order.skuIds[0]} 库存不足，缺 1 盒`;
  } else {
    order.status = "locked";
    order.deadline = Date.now() + LOCK_DURATION;
  }
  persistCheckout();
}
function handleCheckoutClick(button) {
  const id =
    button.dataset.cartPlus ||
    button.dataset.cartMinus ||
    button.dataset.cartRemove;
  if (id) {
    const line = checkoutState.lines[id];
    if (button.dataset.cartRemove) delete checkoutState.lines[id];
    else if (button.dataset.cartPlus) {
      if (!Number.isSafeInteger(line.boxes + 1)) {
        alert("盒数超出范围，请调整");
        return true;
      }
      line.boxes++;
    } else line.boxes = Math.max(1, line.boxes - 1);
    quantities = checkoutQuantities();
    persistCheckout();
    render();
    const focusAttribute = button.dataset.cartPlus
      ? "cartPlus"
      : button.dataset.cartMinus
        ? "cartMinus"
        : "";
    if (focusAttribute) {
      const control = [
        ...document.querySelectorAll("[data-cart-plus], [data-cart-minus]"),
      ].find((item) => item.dataset[focusAttribute] === id);
      control?.focus({ preventScroll: true });
    }
    return true;
  }
  const action =
    button.dataset.checkoutAction ||
    (button.dataset.action === "open-cart" ? "cart" : "");
  if (!action) return false;
  if (action === "shop") setPage("preview");
  if (action === "cart") setPage("cart");
  if (action === "checkout") setPage("checkout");
  if (action === "existing-order") setPage("lock");
  if (action === "accept-prices") {
    cartLines().forEach((item) => {
      if (item.price != null) item.line.unitFen = item.price;
    });
    persistCheckout();
    render();
  }
  if (action === "accept-freight") {
    checkoutState.quoteFreightFen = currentFreightFen();
    persistCheckout();
    render();
  }
  if (action === "submit") {
    const lines = cartLines();
    if (
      cartProblem(lines) ||
      priceChanges(lines).length ||
      currentFreightFen() !==
        (checkoutState.quoteFreightFen ?? currentFreightFen()) ||
      checkoutState.order
    ) {
      render();
      return true;
    }
    checkoutState.order = {
      id: `DEMO-${crypto.randomUUID().slice(0, 8).toUpperCase()}`,
      status: "pending",
      skuIds: lines.map((item) => item.id),
      totalFen: cartTotals(
        lines,
        checkoutState.quoteFreightFen ?? currentFreightFen(),
      ).totalFen,
    };
    simulateLock();
    setPage("lock");
  }
  if (action === "retry") {
    simulateLock();
    setPage("lock");
  }
  if (action === "adjust" && checkoutState.order?.status === "shortage") {
    delete checkoutState.order;
    setPage("cart");
  }
  if (action === "payment-demo")
    alert("本地演示未接入微信支付，不会产生付款。");
  return true;
}
function handleCheckoutChange(target) {
  if (!target.dataset.cartQuantity) return false;
  const line = checkoutState.lines[target.dataset.cartQuantity];
  const value = Number(target.value);
  if (target.validity.badInput || !Number.isSafeInteger(value) || value < 1) {
    alert("盒数请输入大于零的整数");
    target.value = line.boxes;
    return true;
  }
  line.boxes = value;
  quantities = checkoutQuantities();
  persistCheckout();
  refreshCartSummary();
  return true;
}
function refreshCartSummary() {
  const lines = cartLines();
  const totals = cartTotals(lines);
  const count = document.querySelector(".cart-count");
  const hint = document.querySelector(".cart-hint");
  const subtotal = document.querySelector(".checkout-bar strong");
  if (count) count.textContent = `已选 ${totals.boxes} 盒`;
  if (hint)
    hint.textContent = cartProblem(lines) || "结算前会再次核对价格与库存";
  if (subtotal) subtotal.textContent = showFen(totals.goodsFen);
  for (const item of lines) {
    const row = [...document.querySelectorAll("[data-cart-line]")].find(
      (element) => element.dataset.cartLine === item.id,
    );
    if (!row) continue;
    let error = row.querySelector(".line-error");
    if (item.problem && !error) {
      error = document.createElement("div");
      error.className = "line-error";
      row.querySelector(".line-price").after(error);
    }
    if (error && item.problem) error.textContent = item.problem;
    else if (error) error.remove();
  }
}
setInterval(() => {
  if (
    typeof view === "undefined" ||
    view !== "lock" ||
    checkoutState.order?.status !== "locked"
  )
    return;
  const remaining = Math.max(
    0,
    Math.ceil((checkoutState.order.deadline - Date.now()) / 1000),
  );
  const countdown = document.querySelector(".countdown");
  if (!remaining && countdown) {
    render();
    return;
  }
  if (countdown)
    countdown.textContent = `${String(Math.floor(remaining / 60)).padStart(2, "0")}:${String(remaining % 60).padStart(2, "0")}`;
}, 1000);
