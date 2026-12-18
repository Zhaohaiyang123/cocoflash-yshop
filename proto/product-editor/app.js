const $ = (s) => document.querySelector(s);
let tab = "spec",
  published = false,
  pageNo = 0,
  sel = {},
  dims = [
    { name: "颜色", values: ["棕色", "灰色"] },
    { name: "光度", values: ["0", "100", "125"] },
  ],
  rows = [
    {
      article: "货品 A",
      id: "SKU-001",
      original: "棕色 / 0",
      bar: "690001",
      stock: 18,
      price: "98 / 88 / 78",
      pick: ["棕色", "0"],
    },
    {
      article: "货品 B",
      id: "SKU-002",
      original: "灰色 / 100",
      bar: "690002",
      stock: 9,
      price: "108 / 98 / 88",
      pick: ["灰色", "100"],
    },
    {
      article: "货品 C",
      id: "SKU-003",
      original: "棕色 / 125",
      bar: "690003",
      stock: 0,
      price: "98 / 88 / 78",
      pick: ["棕色", "125"],
    },
  ];
const esc = (v) =>
  String(v).replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
let images = ["../assets/demo-products.jpg", "certificate.svg"];
const issues = () =>
  !rows.length ||
  rows.some((r) => r.pick.some((v) => !v)) ||
  new Set(rows.map((r) => r.pick.join("|"))).size !== rows.length;
function show(title, body) {
  $("#dialogBody").innerHTML = `<h2>${title}</h2>${body}`;
  $("#dialog").showModal();
}
$("#close").onclick = () => $("#dialog").close();
function render() {
  $("#status").textContent = published ? "已上架" : "未上架";
  $("#listing").textContent = published ? "下架" : "上架";
  document
    .querySelectorAll("#tabs button")
    .forEach((b) => b.classList.toggle("on", b.dataset.tab === tab));
  let h = "";
  if (tab === "basic")
    h =
      '<p>商品名称</p><input value="晨雾彩色日抛"><p>分类　隐形眼镜 / 日抛</p><p>本地演示，刷新后不保存。</p>';
  if (tab === "media")
    h = ["商品主图", "公开资质"]
      .map(
        (n, i) =>
          `<div class="media"><strong>${n}</strong><button class="image-tile" onclick="media(${i})" aria-label="查看或替换${n}"><img src="${images[i]}" alt="${n}"></button><span>点击图片查看或替换</span></div>`,
      )
      .join("");
  if (tab === "spec") {
    h =
      '<div class="title"><div><h3>销售维度</h3><p>设置顾客看到的名称和值，再绑定已有 ERP 规格。</p></div><button onclick="addDim()">＋ 添加维度</button></div>';
    dims.forEach((d, i) => {
      h += `<div><input value="${esc(d.name)}" onchange="dims[${i}].name=this.value;render()"> <button onclick="addValue(${i})">＋ 添加值</button><div class="chips">${d.values.map((v, j) => `<button class="chip" onclick="renameValue(${i},${j})">${esc(v)} ✎</button>`).join("")}</div></div>`;
    });
    h += `<div class="title"><h3>关联吉客云货品与 SKU</h3><button onclick="addArticle()">＋ 添加吉客云货品</button></div><p>原始规格、条码、库存和价格只读。</p>${issues() ? '<p class="warning">有未绑定或重复组合，请调整后上架。</p>' : ""}<table><thead><tr><th>货品 / SKU</th><th>原始规格 / 条码</th><th>库存</th><th>零售 / 门店 / 批发</th>${dims.map((d) => `<th>${esc(d.name)}</th>`).join("")}<th></th></tr></thead><tbody>${rows.map((r, i) => `<tr><td>${r.article}<br>${r.id}</td><td>${r.original}<br>${r.bar}</td><td>${r.stock}</td><td>¥ ${r.price}</td>${dims.map((d, j) => `<td><select onchange="assign(${i},${j},this.value)"><option value="">未绑定</option>${d.values.map((v) => `<option ${v === r.pick[j] ? "selected" : ""}>${esc(v)}</option>`).join("")}</select></td>`).join("")}<td><button onclick="rows.splice(${i},1);sel={};render()">移出</button></td></tr>`).join("")}</tbody></table>`;
  }
  if (tab === "history")
    h = `<details ${pageNo ? "open" : ""} ontoggle="if(this.open&&!pageNo){pageNo=1;render()}"><summary>价格与上下架记录　点击加载</summary>${pageNo ? `<div class="scroll"><table>${Array.from({ length: 6 }, (_, i) => `<tr><td>2026-12-${15 - pageNo}</td><td>${i % 2 ? "价格调整" : "上下架"}</td><td>演示记录 ${pageNo}-${i + 1}</td><td>运营员</td></tr>`).join("")}</table></div><p><button onclick="pageNo--;render()" ${pageNo === 1 ? "disabled" : ""}>上一页</button> 第 ${pageNo} 页 <button onclick="pageNo++;render()" ${pageNo === 3 ? "disabled" : ""}>下一页</button></p>` : ""}</details>`;
  $("#body").innerHTML = h;
  preview();
}
function preview() {
  let h = "";
  dims.forEach((d, i) => {
    h += `<strong>${esc(d.name)}</strong><div class="chips">${d.values
      .map((v, j) => {
        let valid = rows.some(
          (r) =>
            r.pick[i] === v &&
            r.pick.every((x, j) => j === i || !sel[j] || x === sel[j]),
        );
        return `<button class="chip ${sel[i] === v ? "selected" : ""}" ${valid ? "" : "disabled"} onclick="choose(${i},${j})">${esc(v)}</button>`;
      })
      .join("")}</div>`;
  });
  let m = rows.filter((r) =>
    dims.every((_, i) => sel[i] && r.pick[i] === sel[i]),
  );
  h +=
    m.length === 1
      ? `<p class="price">¥ ${m[0].price.split(" / ")[0]}</p><p>SKU ${m[0].id} · 库存 ${m[0].stock} ${m[0].stock ? "" : "· 暂无库存"}</p>`
      : `<p class="warning">${m.length > 1 ? "组合重复，无法选择" : "请选择已绑定的完整组合"}</p>`;
  $("#preview").innerHTML =
    h + '<p><button onclick="sel={};preview()">重置选择</button></p>';
}
function choose(i, j) {
  let v = dims[i].values[j];
  if (sel[i] === v) delete sel[i];
  else sel[i] = v;
  preview();
}
function assign(i, j, v) {
  rows[i].pick[j] = v;
  sel = {};
  render();
}
function addDim() {
  let n = prompt("维度名称");
  if (n) {
    dims.push({ name: n, values: [] });
    rows.forEach((r) => r.pick.push(""));
    render();
  }
}
function addValue(i) {
  let v = prompt("添加规格值");
  if (v && !dims[i].values.includes(v)) {
    dims[i].values.push(v);
    render();
  }
}
function renameValue(i, j) {
  let old = dims[i].values[j],
    v = prompt("修改规格值", old);
  if (v && !dims[i].values.includes(v)) {
    dims[i].values[j] = v;
    rows.forEach((r) => {
      if (r.pick[i] === old) r.pick[i] = v;
    });
    sel = {};
    render();
  }
}
function addArticle() {
  if (rows.some((r) => r.id === "SKU-004")) return alert("演示货品已添加");
  rows.push({
    article: "货品 D",
    id: "SKU-004",
    original: "原始规格 D",
    bar: "690004",
    stock: 12,
    price: "118 / 108 / 98",
    pick: dims.map(() => ""),
  });
  render();
}
function media(i) {
  show(
    i ? "公开资质" : "商品主图",
    `<p>本地演示附件，只在当前页面预览</p><img src="${images[i]}" alt="预览"><p><label>替换本地图片 <input id="mediaFile" type="file" accept="image/*"></label></p>`,
  );
  $("#mediaFile").onchange = (e) => {
    const f = e.target.files[0];
    if (!f) return;
    const reader = new FileReader();
    reader.onload = () => {
      images[i] = reader.result;
      $("#dialogBody img").src = images[i];
      render();
    };
    reader.readAsDataURL(f);
  };
}
$("#listing").onclick = () => {
  if (!published && issues())
    return alert("无法上架：请绑定所有规格并消除重复组合");
  if (confirm(`确认${published ? "下架" : "上架"}此演示商品？`)) {
    published = !published;
    render();
  }
};
document.querySelectorAll("#tabs button").forEach(
  (b) =>
    (b.onclick = () => {
      tab = b.dataset.tab;
      render();
    }),
);
$("#edit").onclick = $("#editTop").onclick = () =>
  $("#editor").scrollIntoView({ behavior: "smooth" });
render();
