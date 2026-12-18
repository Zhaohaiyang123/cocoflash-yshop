const app = document.querySelector("#app");
let currentId = "";
let filter = "";
let error = "";
const reviewer = () => staffRole() === "reviewer";
function shell(body) {
  return html`<div class="admin-shell">
    <aside class="admin-nav">
      <div class="admin-brand">CocoFlash<small>可可闪电</small></div>
      <div class="nav-selected">▦　客户资格</div>
    </aside>
    <main class="admin-main">
      <header class="admin-top">
        客户管理 / 资格审核
        <span>本地模拟 · ${reviewer() ? "审核岗位" : "商品维护岗位"}</span>
      </header>
      <div class="admin-content">${body}</div>
    </main>
  </div>`;
}
function deniedPage() {
  return shell(
    '<div class="admin-card denied"><h1>没有客户资格审核权限</h1><p>当前模拟岗位只负责商品维护，不能查看客户证照或处理审核。</p></div>',
  );
}
function listPage(records) {
  const q = filter.trim().toLowerCase();
  const visible = records.filter(
    (r) =>
      !q ||
      [r.name, r.code, r.id].some((value) => value.toLowerCase().includes(q)),
  );
  return shell(
    html`<div class="admin-heading">
        <div>
          <div class="eyebrow">客户管理</div>
          <h1>资格审核</h1>
          <p>核对申请、资质与已有档案</p>
        </div>
        <span class="permission-tag">客户资质审核岗位</span>
      </div>
      <section class="admin-card">
        <div class="search-bar">
          <label class="sr-only" for="search">搜索主体或证件号</label
          ><input
            id="search"
            value="${escapeText(filter)}"
            placeholder="搜索主体、证件号或账号"
          /><button data-action="search">搜索</button
          ><button data-action="reset">重置</button
          ><span class="muted">${visible.length} 条申请</span>
        </div>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>购买主体</th>
                <th>申请身份</th>
                <th>联系人</th>
                <th>证件号（模拟）</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              ${visible
                .map(
                  (record) =>
                    html`<tr>
                      <td>
                        <b>${escapeText(record.name)}</b>
                        <div class="small">${record.id}</div>
                      </td>
                      <td>${tiers[record.kind]}</td>
                      <td>${escapeText(maskContact(record.phone))}</td>
                      <td>${escapeText(record.code)}</td>
                      <td>
                        <span
                          class="pill ${record.status === "approved" ? "good" : ""}"
                          >${titles[record.status]}</span
                        >
                      </td>
                      <td>
                        <button class="text-button" data-open="${record.id}">
                          查看审核
                        </button>
                      </td>
                    </tr>`,
                )
                .join("")}
            </tbody>
          </table>
          ${visible.length ? "" : '<div class="empty">没有找到申请</div>'}
        </div>
      </section>`,
  );
}
function history(record) {
  return record.history.length
    ? [...record.history]
        .reverse()
        .map(
          (item) =>
            html`<div class="history-row">
              <b>${escapeText(item.action)}</b
              ><span>${escapeText(item.time)} · ${escapeText(item.actor)}</span
              >${item.detail ? html`<p>${escapeText(item.detail)}</p>` : ""}
            </div>`,
        )
        .join("")
    : '<p class="muted">暂无办理记录</p>';
}
function reviewControls(record, conflict, matchesExisting) {
  if (record.status !== "pending") {
    return html`<p class="muted">
      ${record.status === "approved" ? "资格已通过；状态变化会保留审核记录。" : "等待顾客提交或补充后再处理。"}
    </p>`;
  }
  const representative = matchesExisting
    ? html`<label class="check"
        ><input
          type="checkbox"
          id="representative"
        />已确认申请人可代表该门店</label
      >`
    : "";
  return html`<label class="check"
      ><input type="checkbox" id="verified" />已核对主体、经营范围与材料</label
    >
    ${representative}
    <button
      class="primary full"
      data-action="approve"
      ${conflict ? "disabled" : ""}
    >
      ${matchesExisting ? "确认绑定并通过" : "审核通过"}
    </button>
    <label class="field"
      >需要补充的内容<textarea
        id="feedback"
        placeholder="例如：请补充经营范围或有效证照"
      ></textarea>
    </label>
    <button class="full" data-action="needs">退回补充材料</button>`;
}
function bindingNotice(conflict, matchesExisting) {
  if (conflict)
    return html`<div class="notice warning">
      <b>需要人工核对</b><br />${escapeText(conflict)}。不能直接通过。
    </div>`;
  if (matchesExisting)
    return html`<div class="notice">
      <b>找到已有门店档案</b><br />${existingStore.id} ·
      ${escapeText(existingStore.name)}
    </div>`;
  return '<div class="notice">未匹配示例老门店档案，按新主体审核。</div>';
}
function statusActions(record) {
  if (record.status !== "approved") return "";
  return html`<div class="actions">
      <button data-action="expire">模拟证照到期</button
      ><button data-action="suspend">停用资格</button>
    </div>
    <p class="hint-line">
      未付进货单关闭付款入口；已付未发订单交工作人员核实。本页只展示设计。
    </p>`;
}
function detailPage(record, records) {
  const conflict = collision(record, records);
  const matchesExisting = matchesExistingStore(record);
  return shell(
    html`<div class="admin-heading">
        <div>
          <button class="back" data-action="back">‹ 返回申请列表</button>
          <h1>申请审核</h1>
          <p>${record.id} · ${titles[record.status]}</p>
        </div>
        <span class="permission-tag">客户资质审核岗位</span>
      </div>
      ${error ? html`<div class="notice warning" role="alert">${escapeText(error)}</div>` : ""}
      <div class="admin-grid">
        <div class="admin-stack">
          <section class="admin-card">
            <div class="section-head">
              <h2>购买主体</h2>
              <span class="pill">${tiers[record.kind]}</span>
            </div>
            <div class="details-grid">
              <div><span>主体名称</span><b>${escapeText(record.name)}</b></div>
              <div>
                <span>证件号（模拟）</span><b>${escapeText(record.code)}</b>
              </div>
              <div>
                <span>联系人</span
                ><b
                  >${escapeText(record.contact)} ·
                  ${escapeText(maskContact(record.phone))}</b
                >
              </div>
              <div>
                <span>经营范围</span
                ><b>${escapeText(record.scope || "未填写")}</b>
              </div>
              <div>
                <span>证照有效期</span
                ><b>${escapeText(record.expiry || "未填写")}</b>
              </div>
              <div>
                <span>绑定档案</span
                ><b>${escapeText(record.binding || "未绑定")}</b>
              </div>
            </div>
          </section>
          <section class="admin-card">
            <h2>私有材料</h2>
            <div class="material-row">
              <div>
                <b>经营证照</b>
                <div class="small">
                  ${record.document ? "已提供本地模拟材料" : "未提供"}
                </div>
              </div>
              ${record.document ? '<button data-action="material">查看模拟材料</button>' : ""}
            </div>
            <div class="hint-line">
              仅本人和获准审核人员可看。此原型只演示界面，不具备真实权限保护。
            </div>
          </section>
          <section class="admin-card">
            <h2>审核记录</h2>
            ${history(record)}
          </section>
        </div>
        <aside class="admin-stack">
          <section class="admin-card">
            <h2>核对与处理</h2>
            ${bindingNotice(conflict, matchesExisting)}
            ${reviewControls(record, conflict, matchesExisting)}
            ${statusActions(record)}
          </section>
        </aside>
      </div>`,
  );
}
function render() {
  if (!reviewer()) {
    app.innerHTML = deniedPage();
    return;
  }
  const records = readRecords();
  const record = records.find((item) => item.id === currentId);
  app.innerHTML = record ? detailPage(record, records) : listPage(records);
}
function showMaterial(record) {
  if (!reviewer() || !protectedMaterial(record, "staff")) {
    error = "当前岗位不能查看材料";
    render();
    return;
  }
  document.body.insertAdjacentHTML(
    "beforeend",
    html`<dialog class="material-dialog" aria-labelledby="material-title">
      <div class="dialog-head">
        <h2 id="material-title">模拟私有材料</h2>
        <button data-close aria-label="关闭">✕</button>
      </div>
      <div class="document-placeholder">
        <b>模拟经营证照</b>
        <p>${escapeText(record.name)}</p>
        <small>本地示例 · 非真实证件</small>
      </div>
      <p class="small">仅模拟授权审核人员查看；没有真实文件或临时链接。</p>
    </dialog>`,
  );
  const dialog = document.querySelector(".material-dialog");
  dialog
    .querySelector("[data-close]")
    .addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => dialog.remove());
  dialog.showModal();
}
function showReviewError(message) {
  error = message;
  let alert = app.querySelector('[role="alert"]');
  if (!alert) {
    alert = document.createElement("div");
    alert.className = "notice warning";
    alert.setAttribute("role", "alert");
    app.querySelector(".admin-grid").before(alert);
  }
  alert.textContent = message;
}
function approve() {
  if (!reviewer()) return;
  const records = readRecords();
  const record = records.find((item) => item.id === currentId);
  if (!record || record.status !== "pending") {
    showReviewError("当前状态不能审核通过");
    return;
  }
  const conflict = collision(record, records);
  if (conflict) {
    showReviewError(conflict);
    return;
  }
  if (
    !record.document ||
    !record.scope ||
    !record.expiry ||
    record.expiry < todayLocal()
  ) {
    showReviewError("缺少有效证照、经营范围或有效期，请先退回补充");
    return;
  }
  if (!document.querySelector("#verified")?.checked) {
    showReviewError("请先确认已核对主体、经营范围与材料");
    return;
  }
  const matchesExisting = matchesExistingStore(record);
  if (matchesExisting && !document.querySelector("#representative")?.checked) {
    showReviewError("请先确认申请人可代表已有门店");
    return;
  }
  updateRecord(record.id, (item) => {
    item.status = "approved";
    item.binding = matchesExisting ? existingStore.id : `SUBJECT-${item.id}`;
    item.reservedIdentities = item.reservedIdentities || [];
    if (
      !item.reservedIdentities.some(
        (identity) =>
          canonicalIdentifier(identity.code) ===
            canonicalIdentifier(item.code) &&
          normalizedName(identity.name) === normalizedName(item.name),
      )
    ) {
      item.reservedIdentities.push({
        name: item.name,
        code: canonicalIdentifier(item.code),
      });
    }
    addHistory(
      item,
      matchesExisting ? "绑定门店并通过" : "审核通过",
      "模拟审核员",
      `绑定 ${item.binding}`,
    );
  });
  error = "";
  render();
}
function requestMaterials() {
  if (!reviewer()) return;
  const reason = document.querySelector("#feedback")?.value.trim();
  if (!reason) {
    showReviewError("请填写需要补充的内容");
    return;
  }
  const record = readRecords().find((item) => item.id === currentId);
  if (!record || record.status !== "pending") {
    showReviewError("当前状态不能退回");
    return;
  }
  updateRecord(record.id, (item) => {
    item.status = "needs";
    item.feedback = reason;
    addHistory(item, "退回补充材料", "模拟审核员", reason);
  });
  error = "";
  render();
}
app.addEventListener("click", (event) => {
  const button = event.target.closest("button");
  if (!button || !reviewer()) return;
  if (button.dataset.open) {
    currentId = button.dataset.open;
    error = "";
    render();
    return;
  }
  const action = button.dataset.action;
  if (action === "back") {
    currentId = "";
    error = "";
    render();
  }
  if (action === "search") {
    filter = document.querySelector("#search").value;
    render();
  }
  if (action === "reset") {
    filter = "";
    render();
  }
  if (action === "material") {
    const record = readRecords().find((item) => item.id === currentId);
    if (record) showMaterial(record);
  }
  if (action === "approve") approve();
  if (action === "needs") requestMaterials();
  if (action === "expire" || action === "suspend") {
    const record = readRecords().find((item) => item.id === currentId);
    if (!record || record.status !== "approved") {
      error = "只有已通过的资格可以停用或标记到期";
      render();
      return;
    }
    updateRecord(record.id, (item) => {
      item.status = action === "expire" ? "expired" : "suspended";
      addHistory(
        item,
        action === "expire" ? "模拟证照到期" : "资格停用",
        "模拟审核员",
        "进货资格停止；历史记录保留",
      );
    });
    error = "";
    render();
  }
});
app.addEventListener("keydown", (event) => {
  if (event.key === "Enter" && event.target.id === "search") {
    filter = event.target.value;
    render();
  }
});
window.addEventListener("storage", render);
render();
