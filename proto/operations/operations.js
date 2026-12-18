// Local-only presentation mock. No product, file, warehouse or account service is used.
const html = (parts, ...values) =>
  parts.reduce(
    (result, part, index) => result + part + (values[index] ?? ""),
    "",
  );
const app = document.querySelector("#app");
const KEY = "cocoflash-operations-design-v1";
const readonly = sessionStorage.getItem("cocoflash-operations-mode") === "read";
const actor = "模拟商品维护员";
const categories = ["日抛", "月抛", "配件"];
const dimensions = ["镜片直径", "着色直径", "花色", "度数", "抛期"];
const defaultState = {
  category: "日抛",
  categoryFilters: {
    日抛: ["镜片直径", "花色"],
    月抛: ["着色直径", "花色"],
    配件: [],
  },
  retailFen: 8800,
  listed: true,
  assets: {
    photo: {
      selected: null,
      published: { name: "初始商品图片（模拟）", time: "本地示例", data: null },
      previous: null,
    },
    registration: {
      selected: null,
      published: {
        name: "初始注册资料（模拟占位）",
        time: "本地示例",
        data: null,
      },
      previous: null,
    },
  },
  history: [],
  sync: {
    completeAt: "本地示例 · 完整读取",
    version: 1,
    pages: 2,
    stock: 12,
    failure: null,
    events: [],
  },
};
function loadState() {
  try {
    return (
      JSON.parse(sessionStorage.getItem(KEY)) || structuredClone(defaultState)
    );
  } catch {
    return structuredClone(defaultState);
  }
}
let state = loadState();
let categoryDraft = state.category;
let inspectCategory = state.category;
let filtersDraft = structuredClone(state.categoryFilters);
let priceDraft = (state.retailFen / 100).toFixed(2);
let listingDraft = state.listed ? "on" : "off";
let message = "";
let warning = false;
let viewing = null;
const fileRevision = { photo: 0, registration: 0 };
const fileChecking = { photo: false, registration: false };
const VALIDATION_VERSION = "local-content-v1";
function persist() {
  try {
    sessionStorage.setItem(KEY, JSON.stringify(state));
    return true;
  } catch {
    return false;
  }
}
function esc(value) {
  return String(value ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
}
function money(fen) {
  return `¥${(fen / 100).toFixed(2)}`;
}
function now() {
  return new Date().toLocaleString("zh-CN", { hour12: false });
}
function logChange(item, before, after) {
  state.history.unshift({ item, before, after, actor, time: now() });
}
function setMessage(text, isWarning = false) {
  message = text;
  warning = isWarning;
}
function activeFilters(category) {
  return filtersDraft[category] || [];
}
function assetName(key) {
  return key === "photo" ? "商品图片" : "公开注册资料";
}
function shell(body) {
  return html`<div class="shell">
    <aside class="sidebar">
      <div class="brand">CocoFlash<small>可可闪电</small></div>
      <div class="nav"><span>▦　商品管理</span></div>
    </aside>
    <main class="main">
      <div class="top">
        <span>商品管理 / 运营资料</span
        ><span class="badge"
          >本地模拟 · ${readonly ? "只读查看员" : "商品维护员"}</span
        >
      </div>
      <div class="content">${body}</div>
    </main>
  </div>`;
}
function assetCard(key) {
  const asset = state.assets[key];
  const accept =
    key === "photo"
      ? "image/png,image/jpeg"
      : "image/png,image/jpeg,application/pdf";
  return html`<section class="asset-card">
    <div class="asset-head">
      <div>
        <h3>${assetName(key)}</h3>
        <div class="sub">
          ${key === "photo" ? "仅本地选择 JPG / PNG" : "公开资料示例；PDF 仅支持未加密、非增量的普通交叉引用表格式"}
        </div>
      </div>
    </div>
    <div class="asset-columns">
      <div>
        <span class="asset-label">已选择 · 未发布</span
        ><b>${esc(asset.selected?.name || "尚未选择")}</b
        >${asset.selected?.validated === VALIDATION_VERSION ? html`<button class="link" data-view="${key}:selected">查看所选文件</button>` : asset.selected ? '<div class="sub">旧草稿需重新选择并检查后才能发布。</div>' : ""}
        ${fileChecking[key] ? '<div class="sub">正在检查文件内容…</div>' : ""}
      </div>
      <div>
        <span class="asset-label">当前已发布版本</span
        ><b>${esc(asset.published.name)}</b>
        <div class="sub">${esc(asset.published.time)}</div>
        ${asset.published.data ? html`<button class="link" data-view="${key}:published">查看已发布版本</button>` : '<div class="sub">示例占位，不代表真实文件</div>'}
      </div>
    </div>
    ${asset.previous ? html`<div class="sub previous">上一个发布版本：${esc(asset.previous.name)} · ${esc(asset.previous.time)} ${asset.previous.data ? html`<button class="link" data-view="${key}:previous">查看</button>` : ""}</div>` : ""}
    <label class="file-label"
      >选择${assetName(key)}<input
        type="file"
        data-file="${key}"
        accept="${accept}"
        ${readonly || fileChecking[key] ? "disabled" : ""}
    /></label>
    <button
      data-publish-asset="${key}"
      ${readonly || fileChecking[key] || asset.selected?.validated !== VALIDATION_VERSION ? "disabled" : ""}
    >
      发布已选${assetName(key)}
    </button>
  </section>`;
}
function filterSection() {
  return html`<section class="card">
    <h2>商城分类与筛选</h2>
    <div class="grid">
      <label class="field"
        >商品所属分类<select
          id="product-category"
          ${readonly ? "disabled" : ""}
        >
          ${categories.map((c) => html`<option ${categoryDraft === c ? "selected" : ""}>${c}</option>`).join("")}
        </select></label
      ><label class="field"
        >查看分类筛选<select id="inspect-category">
          ${categories.map((c) => html`<option ${inspectCategory === c ? "selected" : ""}>${c}</option>`).join("")}
        </select></label
      >
    </div>
    <div class="sub">分别设置每个分类；镜片直径与着色直径是不同筛选项。</div>
    <div class="filter-list">
      ${dimensions.map((d) => html`<label><input type="checkbox" data-filter="${d}" ${activeFilters(inspectCategory).includes(d) ? "checked" : ""} ${readonly ? "disabled" : ""} /> ${d}</label>`).join("")}
    </div>
    <div class="sub">
      ${inspectCategory}当前已保存：${esc(state.categoryFilters[inspectCategory].join("、") || "未启用筛选")}
    </div>
    <div class="actions">
      <button
        class="primary"
        data-action="save-category"
        ${readonly ? "disabled" : ""}
      >
        保存分类与筛选
      </button>
    </div>
  </section>`;
}
function listingSection() {
  return html`<section class="card">
    <h2>价格与上架</h2>
    <div class="notice">
      货品编号 TEST-A01、原始规格和库存只读；此处金额仅为测试价格。
    </div>
    <div class="grid">
      <label class="field"
        >零售价 / 元<input
          id="retail"
          type="text"
          inputmode="decimal"
          value="${esc(priceDraft)}"
          ${readonly ? "disabled" : ""} /></label
      ><label class="field"
        >商城上架状态<select id="listing" ${readonly ? "disabled" : ""}>
          <option value="on" ${listingDraft === "on" ? "selected" : ""}>
            已上架
          </option>
          <option value="off" ${listingDraft === "off" ? "selected" : ""}>
            已下架
          </option>
        </select></label
      >
    </div>
    <div class="sub">
      当前已保存：${money(state.retailFen)} ·
      ${state.listed ? "已上架" : "已下架"}　|　模拟 ERP
      可售库存：${state.sync.stock} 盒（只读）
    </div>
    <div class="actions">
      <button
        class="primary"
        data-action="save-listing"
        ${readonly ? "disabled" : ""}
      >
        保存价格与状态
      </button>
    </div>
  </section>`;
}
function historySection() {
  return html`<section class="card">
    <h2>价格与上下架记录</h2>
    ${
      state.history.filter((h) => ["零售价", "上架状态"].includes(h.item))
        .length
        ? html`<div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>项目</th>
                  <th>修改前</th>
                  <th>修改后</th>
                  <th>操作人 / 时间</th>
                </tr>
              </thead>
              <tbody>
                ${state.history
                  .filter((h) => ["零售价", "上架状态"].includes(h.item))
                  .map(
                    (h) =>
                      html`<tr>
                        <td>${esc(h.item)}</td>
                        <td>${esc(h.before)}</td>
                        <td>${esc(h.after)}</td>
                        <td>
                          ${esc(h.actor)}
                          <div class="sub">${esc(h.time)}</div>
                        </td>
                      </tr>`,
                  )
                  .join("")}
              </tbody>
            </table>
          </div>`
        : '<div class="sub">本次演示还没有修改记录。</div>'
    }
  </section>`;
}
function syncSection() {
  const sync = state.sync;
  return html`<section class="card">
    <h2>同步记录</h2>
    <div class="sync-grid">
      <div>
        <span class="sub">上次完整读取</span><b>${esc(sync.completeAt)}</b>
        <div class="sub">
          ${sync.pages} 页完整 · 版本 ${sync.version} · TEST-A01 库存
          ${sync.stock} 盒
        </div>
      </div>
      <div>
        <span class="sub">后续读取</span>${
          sync.failure
            ? html`<b class="danger">第 ${sync.failure.page} 页未读到</b>
                <div class="sub">${esc(sync.failure.at)} · 影响 TEST-A01</div>
                <div class="sub">保留上次完整数据，未把未知库存当作零。</div>`
            : "<b>没有待处理的模拟缺页</b>"
        }
      </div>
    </div>
    ${
      (sync.events || []).length
        ? html`<details class="sync-history">
            <summary>查看模拟同步记录</summary>
            ${sync.events.map((item) => html`<div class="sub">${esc(item.at)} · ${esc(item.text)}</div>`).join("")}
          </details>`
        : ""
    }
    <div class="actions">
      <button data-action="fail-sync" ${readonly ? "disabled" : ""}>
        模拟第 2 页失败</button
      ><button
        data-action="recover-sync"
        ${readonly || !sync.failure ? "disabled" : ""}
      >
        补读完整模拟数据
      </button>
    </div>
  </section>`;
}
function render() {
  app.innerHTML = shell(
    html`<div class="heading">
        <div>
          <a class="link" href="../index.html">← 返回商品列表</a>
          <h1>运营资料与记录</h1>
          <div class="muted">
            云柔日抛 · TEST-A01　|　本地独立模拟，不连接 ERP
          </div>
        </div>
        <a class="link" href="test.html">切换演示岗位</a>
      </div>
      ${message ? html`<div class="notice ${warning ? "issue" : ""} message" role="status">${esc(message)}</div>` : ""}
      <div class="stack">
        ${filterSection()}
        <section class="card">
          <h2>图片与公开资料</h2>
          <div class="sub">
            文件留在本浏览器标签页，仅用于设计演示；不要选择真实证照。
          </div>
          <div class="asset-grid">
            ${assetCard("photo")}${assetCard("registration")}
          </div>
        </section>
        ${listingSection()}${historySection()}${syncSection()}
      </div>`,
  );
}
function showFile(key, version) {
  const item = state.assets[key]?.[version];
  if (!item?.data) return;
  viewing = document.activeElement;
  document.body.insertAdjacentHTML(
    "beforeend",
    html`<dialog class="file-dialog" aria-label="查看本地文件">
      <div class="dialog-head">
        <h2>${esc(item.name)}</h2>
        <button data-close aria-label="关闭">✕</button>
      </div>
      ${item.type === "application/pdf" ? html`<iframe title="本地模拟资料" src="${item.data}"></iframe>` : html`<img alt="本地选中文件" src="${item.data}" />`}
      <p class="sub">仅本地预览，未上传。</p>
    </dialog>`,
  );
  const dialog = document.querySelector(".file-dialog");
  dialog
    .querySelector("[data-close]")
    .addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => {
    dialog.remove();
    viewing?.focus();
  });
  dialog.showModal();
}
function parseFen(input) {
  const value = input.trim();
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return null;
  const [whole, fraction = ""] = value.split(".");
  const fen = Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
  return Number.isSafeInteger(fen) && fen > 0 && fen <= 2147483647 ? fen : null;
}
function commitChange(change) {
  const original = structuredClone(state);
  change();
  if (persist()) return true;
  state = original;
  setMessage("本地存储空间不足，未保存修改。请使用较小的模拟文件。", true);
  return false;
}
app.addEventListener("input", (event) => {
  if (event.target.id === "retail") priceDraft = event.target.value;
});
app.addEventListener("change", async (event) => {
  const target = event.target;
  if (target.id === "inspect-category") {
    inspectCategory = target.value;
    render();
    return;
  }
  if (target.id === "product-category" && !readonly) {
    categoryDraft = target.value;
    render();
    return;
  }
  if (target.id === "listing" && !readonly) {
    listingDraft = target.value;
    return;
  }
  if (target.dataset.filter && !readonly) {
    const values = new Set(activeFilters(inspectCategory));
    if (target.checked) values.add(target.dataset.filter);
    else values.delete(target.dataset.filter);
    filtersDraft[inspectCategory] = dimensions.filter((value) =>
      values.has(value),
    );
    render();
    return;
  }
  if (target.dataset.file && !readonly) {
    const key = target.dataset.file;
    const file = target.files?.[0];
    const revision = ++fileRevision[key];
    if (!file) return;
    const allowed =
      key === "photo"
        ? ["image/png", "image/jpeg"]
        : ["image/png", "image/jpeg", "application/pdf"];
    if (!allowed.includes(file.type) || file.size > 1024 * 1024 || !file.size) {
      fileChecking[key] = false;
      setMessage(
        "请选择不超过 1 MB 的非空 JPG、PNG，或适用的 PDF 模拟文件；原选择与发布版本保留。",
        true,
      );
      render();
      return;
    }
    fileChecking[key] = true;
    setMessage(`正在检查${assetName(key)}，检查完成前不能发布。`);
    render();
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      await validateAssetBytes(bytes, file.type);
      const data = await readDataUrl(file);
      if (revision !== fileRevision[key]) return;
      const saved = commitChange(() => {
        state.assets[key].selected = {
          name: file.name,
          type: file.type,
          data,
          time: now(),
          validated: VALIDATION_VERSION,
        };
      });
      if (saved) setMessage(`已检查并选择${assetName(key)}，尚未发布。`);
    } catch (error) {
      if (revision !== fileRevision[key]) return;
      setMessage(
        `文件检查失败：${error.message || "文件无法读取"}；原有效选择和发布版本保留。`,
        true,
      );
    } finally {
      if (revision === fileRevision[key]) {
        fileChecking[key] = false;
        render();
      }
    }
  }
});
app.addEventListener("click", async (event) => {
  const button = event.target.closest("button");
  if (!button) return;
  if (button.dataset.view) {
    const [key, version] = button.dataset.view.split(":");
    showFile(key, version);
    return;
  }
  if (readonly) {
    setMessage("只读岗位只能查看，不能修改或发布。", true);
    render();
    return;
  }
  if (button.dataset.publishAsset) {
    const key = button.dataset.publishAsset;
    const selected = state.assets[key]?.selected;
    if (fileChecking[key] || selected?.validated !== VALIDATION_VERSION) {
      setMessage("请先选择并检查有效的本地模拟文件。", true);
      render();
      return;
    }
    const revision = ++fileRevision[key];
    fileChecking[key] = true;
    setMessage(`正在复核${assetName(key)}，请稍候。`);
    render();
    try {
      const bytes = bytesFromDataUrl(selected.data, selected.type);
      if (!bytes.length || bytes.length > 1024 * 1024)
        throw new Error("文件大小无效");
      await validateAssetBytes(bytes, selected.type);
      if (revision !== fileRevision[key]) return;
      const saved = commitChange(() => {
        const asset = state.assets[key];
        asset.previous = asset.published;
        asset.published = { ...asset.selected, time: now() };
        asset.selected = null;
      });
      if (saved) setMessage(`${assetName(key)}已在本地演示中更新发布版本。`);
    } catch (error) {
      if (revision !== fileRevision[key]) return;
      commitChange(() => {
        state.assets[key].selected = null;
      });
      setMessage(
        `文件复核失败：${error.message || "文件无法读取"}；已发布版本保留。`,
        true,
      );
    } finally {
      if (revision === fileRevision[key]) {
        fileChecking[key] = false;
        render();
      }
    }
    return;
  }
  const action = button.dataset.action;
  if (action === "save-category") {
    const saved = commitChange(() => {
      state.category = categoryDraft;
      state.categoryFilters = structuredClone(filtersDraft);
    });
    if (saved) setMessage("商城分类和各分类筛选已保存到本次演示。");
  }
  if (action === "save-listing") {
    const fen = parseFen(priceDraft);
    if (fen == null) {
      setMessage("请输入大于零、最多两位小数的零售价，原价格未改变。", true);
      render();
      return;
    }
    const saved = commitChange(() => {
      if (fen !== state.retailFen)
        logChange("零售价", money(state.retailFen), money(fen));
      const nextListed = listingDraft === "on";
      if (nextListed !== state.listed)
        logChange(
          "上架状态",
          state.listed ? "已上架" : "已下架",
          nextListed ? "已上架" : "已下架",
        );
      state.retailFen = fen;
      state.listed = nextListed;
    });
    if (saved) setMessage("价格和上架状态已保存，记录保留在下方。");
  }
  if (action === "fail-sync") {
    const saved = commitChange(() => {
      state.sync.failure = { page: 2, at: now() };
      state.sync.events = state.sync.events || [];
      state.sync.events.unshift({
        at: state.sync.failure.at,
        text: "第 2 页失败 · 影响 TEST-A01 · 保留完整版本",
      });
    });
    if (saved) setMessage("模拟第 2 页读取失败；保留上次完整版本。", true);
  }
  if (action === "recover-sync") {
    if (!state.sync.failure) {
      setMessage("没有待补读的模拟缺页。", true);
      render();
      return;
    }
    const saved = commitChange(() => {
      state.sync.completeAt = `${now()} · 完整读取`;
      state.sync.version += 1;
      state.sync.failure = null;
      state.sync.events = state.sync.events || [];
      state.sync.events.unshift({
        at: now(),
        text: "补读完成 · 完整版本已更新",
      });
    });
    if (saved) setMessage("已补读完整模拟数据，更新最近完整读取记录。");
  }
  render();
});
render();
