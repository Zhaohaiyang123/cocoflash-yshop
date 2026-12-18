const app = document.querySelector("#app");
let editing = false;
let notice = "";
function customerShell(body) {
  return html`<main class="mobile">
    <header class="mobile-top">
      <div class="brand-mark">C</div>
      <div>
        <b>可可闪电</b>
        <div class="small">我的进货资格</div>
      </div>
    </header>
    <div class="demo-strip">本地模拟 · 所有资料均为示例</div>
    <div class="mobile-content">${body}</div>
  </main>`;
}
function historyHtml(record) {
  if (!record.history.length)
    return '<p class="muted">提交后可以在这里查看进度。</p>';
  return html`<div class="timeline">
    ${[...record.history]
      .reverse()
      .map(
        (item) =>
          html`<div class="timeline-item">
            <b>${escapeText(item.action)}</b>
            <div class="small">
              ${escapeText(item.time)} · ${escapeText(item.actor)}
            </div>
            ${item.detail ? html`<p>${escapeText(item.detail)}</p>` : ""}
          </div>`,
      )
      .join("")}
  </div>`;
}
function statusPage(record) {
  const canApply = ["draft", "needs", "expired", "suspended"].includes(
    record.status,
  );
  return customerShell(
    html`<div class="page-intro">
        <span class="eyebrow">我的资料</span>
        <h1>进货资格</h1>
        <p>申请通过后，可以按对应身份查看进货价。</p>
      </div>
      <section class="mobile-card status-card">
        <div class="status-line">
          <div>
            <div class="small">当前申请</div>
            <h2>${titles[record.status]}</h2>
          </div>
          <span class="status-icon"
            >${record.status === "approved" ? "✓" : "·"}</span
          >
        </div>
        <p>${escapeText(qualification(record))}</p>
        ${record.status === "needs" && record.feedback ? html`<div class="notice warning"><b>请补充</b><br />${escapeText(record.feedback)}</div>` : ""}
        ${record.status === "expired" || record.status === "suspended" ? '<div class="notice warning">未付进货单关闭付款入口；已付未发订单需工作人员核实。历史记录保留。</div>' : ""}
        ${canApply ? html`<button class="primary full" data-action="edit">${record.status === "draft" ? "填写申请" : "补充或更新资料"}</button>` : ""}
      </section>
      <section class="mobile-card">
        <div class="section-head">
          <h3>申请信息</h3>
          <span class="pill">${tiers[record.kind]}</span>
        </div>
        <div class="detail-row">
          <span>购买主体</span><b>${escapeText(record.name)}</b>
        </div>
        <div class="detail-row">
          <span>证件号</span><b>${escapeText(record.code)}</b>
        </div>
        <div class="detail-row">
          <span>经营证照</span
          ><b>${record.document ? "已提供模拟材料" : "未提供"}</b>
        </div>
        ${record.document ? '<button class="text-button" data-action="material">查看本人模拟材料</button>' : ""}
      </section>
      <section class="mobile-card">
        <h3>办理进度</h3>
        ${historyHtml(record)}
      </section>`,
  );
}
function editPage(record) {
  const identityLocked = record.history.some(
    (item) => item.action === "审核通过" || item.action === "绑定门店并通过",
  );
  return customerShell(
    html`<div class="page-intro">
        <button class="back" data-action="cancel">‹ 返回进度</button>
        <h1>${record.status === "draft" ? "申请进货资格" : "补充申请资料"}</h1>
        <p>请填写购买主体资料，提交后由工作人员核对。</p>
      </div>
      <form class="mobile-card form-stack" id="application">
        <label
          >申请身份<select id="kind" ${record.history.length ? "disabled" : ""}>
            <option
              value="optical"
              ${record.kind === "optical" ? "selected" : ""}
            >
              眼镜店
            </option>
            <option
              value="wholesale"
              ${record.kind === "wholesale" ? "selected" : ""}
            >
              批发商
            </option>
          </select></label
        >
        <label
          >店铺或公司名称<input
            id="name"
            value="${escapeText(record.name)}"
            ${identityLocked ? "readonly" : ""}
            required
            maxlength="60"
        /></label>
        <label
          >统一社会信用代码（模拟，可含空格或分隔符）<input
            id="code"
            value="${escapeText(record.code)}"
            ${identityLocked ? "readonly" : ""}
            required
            maxlength="40"
        /></label>
        <label
          >联系人<input
            id="contact"
            value="${escapeText(record.contact)}"
            required
            maxlength="40"
        /></label>
        <label
          >模拟联系方式<input
            id="phone"
            value="${escapeText(record.phone)}"
            required
            maxlength="40"
            placeholder="仅填写模拟联系方式"
        /></label>
        <label
          >经营范围<input
            id="scope"
            value="${escapeText(record.scope)}"
            placeholder="填写经营范围"
        /></label>
        <label
          >证照有效期<input
            id="expiry"
            type="date"
            value="${escapeText(record.expiry)}"
        /></label>
        <label
          >经营证照（模拟）<select id="document">
            <option value="no" ${!record.document ? "selected" : ""}>
              暂未提供
            </option>
            <option value="yes" ${record.document ? "selected" : ""}>
              使用本地模拟材料
            </option>
          </select></label
        >
        <div class="notice">
          这里不上传真实证件。材料不足时，工作人员会说明需要补什么。
        </div>
        ${notice ? html`<div class="notice warning" role="alert">${escapeText(notice)}</div>` : ""}
        <button class="primary full" type="submit">提交审核</button>
      </form>`,
  );
}
function render() {
  const record = accountRecord();
  app.innerHTML = record
    ? editing
      ? editPage(record)
      : statusPage(record)
    : customerShell(
        '<section class="mobile-card"><h1>请先选择测试账号</h1><p>当前页面没有选定顾客，不能查看申请或模拟材料。</p><a href="launcher.html">进入测试入口</a></section>',
      );
}
function showMaterial(record) {
  if (!protectedMaterial(record, "customer")) {
    notice = "当前账号不能查看这份材料";
    render();
    return;
  }
  document.body.insertAdjacentHTML(
    "beforeend",
    html`<dialog class="material-dialog" aria-labelledby="material-title">
      <div class="dialog-head">
        <h2 id="material-title">本人模拟材料</h2>
        <button data-close aria-label="关闭">✕</button>
      </div>
      <div class="document-placeholder">
        <b>模拟经营证照</b>
        <p>${escapeText(record.name)}</p>
        <small>本地示例 · 非真实证件</small>
      </div>
      <p class="small">
        仅用于展示本人查看入口；此原型不具备真实文件权限保护。
      </p>
    </dialog>`,
  );
  const dialog = document.querySelector(".material-dialog");
  dialog
    .querySelector("[data-close]")
    .addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => dialog.remove());
  dialog.showModal();
}
app.addEventListener("click", (event) => {
  const button = event.target.closest("button");
  if (!button) return;
  if (button.dataset.action === "edit") {
    editing = true;
    notice = "";
    render();
  }
  if (button.dataset.action === "cancel") {
    editing = false;
    notice = "";
    render();
  }
  if (button.dataset.action === "material") showMaterial(accountRecord());
});
function showFormError(message) {
  notice = message;
  let alert = document.querySelector("#application [role=alert]");
  if (!alert) {
    alert = document.createElement("div");
    alert.className = "notice warning";
    alert.setAttribute("role", "alert");
    document.querySelector("#application button[type=submit]").before(alert);
  }
  alert.textContent = message;
}
app.addEventListener("submit", (event) => {
  if (event.target.id !== "application") return;
  event.preventDefault();
  const current = accountRecord();
  if (
    !current ||
    !["draft", "needs", "expired", "suspended"].includes(current.status)
  ) {
    notice = "当前申请不能重复提交";
    editing = false;
    render();
    return;
  }
  const name = document.querySelector("#name").value.trim();
  const rawCode = document.querySelector("#code").value.trim();
  const code = canonicalIdentifier(rawCode);
  const contact = document.querySelector("#contact").value.trim();
  const phone = document.querySelector("#phone").value.trim();
  if (!name || !code || !contact || !phone) {
    showFormError("请填写购买主体、证件号、联系人和模拟联系方式");
    return;
  }
  const locked = current.history.some(
    (item) => item.action === "审核通过" || item.action === "绑定门店并通过",
  );
  if (
    locked &&
    (normalizedName(name) !== normalizedName(current.name) ||
      code !== canonicalIdentifier(current.code))
  ) {
    showFormError("已绑定的主体不能自行更换，请联系工作人员");
    return;
  }
  updateRecord(current.id, (record) => {
    record.name = name;
    record.code = code;
    record.contact = contact;
    record.phone = phone;
    if (!record.history.length)
      record.kind = document.querySelector("#kind").value;
    record.scope = document.querySelector("#scope").value.trim();
    record.expiry = document.querySelector("#expiry").value;
    record.document = document.querySelector("#document").value === "yes";
    record.status = "pending";
    record.feedback = "";
    addHistory(record, "提交申请", "账号本人", "等待工作人员审核");
  });
  editing = false;
  notice = "";
  render();
});
window.addEventListener("storage", () => {
  if (!editing) render();
});
window.addEventListener("focus", () => {
  if (!editing) render();
});
render();
