const html = (parts, ...values) =>
  parts.reduce((result, part, i) => result + part + (values[i] ?? ""), "");
// Local synthetic examples only. Browser storage and role switches do not provide real security.
const STORE_KEY = "cocoflash-buyer-design-v1";
const ACCOUNT_KEY = "cocoflash-buyer-account";
const STAFF_KEY = "cocoflash-buyer-staff";
const titles = {
  draft: "未提交",
  pending: "待审核",
  needs: "待补材料",
  approved: "已通过",
  suspended: "已停用",
  expired: "已到期",
};
const tiers = { optical: "眼镜店", wholesale: "批发商" };
const samples = [
  {
    id: "ACCOUNT-01",
    name: "新星采购示例",
    code: "TEST-NEW-01",
    contact: "测试联系人",
    phone: "138****0001",
    kind: "wholesale",
    status: "draft",
    document: false,
    scope: "",
    expiry: "",
    binding: "",
    history: [],
  },
  {
    id: "ACCOUNT-02",
    name: "明眸眼镜示例",
    code: "TEST-STORE-02",
    contact: "测试联系人",
    phone: "138****0002",
    kind: "optical",
    status: "pending",
    document: true,
    scope: "本地演示经营范围",
    expiry: "2099-12-31",
    binding: "",
    history: [{ action: "提交申请", actor: "账号本人", time: "本地示例" }],
  },
  {
    id: "ACCOUNT-03",
    name: "远方批发示例",
    code: "TEST-STORE-02",
    contact: "测试联系人",
    phone: "138****0003",
    kind: "wholesale",
    status: "pending",
    document: true,
    scope: "本地演示经营范围",
    expiry: "2099-12-31",
    binding: "",
    history: [{ action: "提交申请", actor: "账号本人", time: "本地示例" }],
  },
];
const existingStore = {
  id: "STORE-DEMO-02",
  name: "明眸眼镜示例",
  code: "TEST-STORE-02",
  account: "ACCOUNT-02",
};
function readRecords() {
  try {
    const data = JSON.parse(localStorage.getItem(STORE_KEY));
    if (Array.isArray(data)) {
      let changed = false;
      for (const record of data) {
        // Older local prototypes retained the bound identity only in the current row.
        if (record.binding && !Array.isArray(record.reservedIdentities)) {
          record.reservedIdentities = [
            { name: record.name, code: canonicalIdentifier(record.code) },
          ];
          changed = true;
        }
        if (
          record.status === "approved" &&
          record.expiry &&
          record.expiry < todayLocal()
        ) {
          record.status = "expired";
          addHistory(
            record,
            "证照到期",
            "本地模拟",
            "进货资格停止；历史记录保留",
          );
          changed = true;
        }
      }
      if (changed) saveRecords(data);
      return data;
    }
  } catch {}
  const data = structuredClone(samples);
  saveRecords(data);
  return data;
}
function saveRecords(records) {
  localStorage.setItem(STORE_KEY, JSON.stringify(records));
}
function escapeText(value) {
  return String(value ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
}
function customerId() {
  return sessionStorage.getItem(ACCOUNT_KEY);
}
function staffRole() {
  return sessionStorage.getItem(STAFF_KEY) || "ordinary";
}
function accountRecord() {
  const id = customerId();
  return id ? readRecords().find((record) => record.id === id) || null : null;
}
function addHistory(record, action, actor, detail = "") {
  record.history.push({
    action,
    actor,
    detail,
    time: new Date().toLocaleString("zh-CN", { hour12: false }),
  });
}
function updateRecord(id, transform) {
  const records = readRecords();
  const record = records.find((item) => item.id === id);
  if (!record) throw new Error("没有找到本地示例申请");
  transform(record);
  saveRecords(records);
  return record;
}
function todayLocal() {
  const date = new Date();
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
}
function maskContact(value) {
  const text = String(value || "");
  if (text.includes("*")) return text;
  return text.length > 4 ? `****${text.slice(-4)}` : "****";
}
// The mock recognizes only letters and digits for its synthetic identifiers.
// Normalizing older values too prevents separators or letter case bypassing a match.
function canonicalIdentifier(value) {
  return String(value || "")
    .normalize("NFKC")
    .toUpperCase()
    .replace(/[^A-Z0-9]/g, "");
}
function normalizedName(value) {
  return String(value || "")
    .normalize("NFKC")
    .trim()
    .replace(/\s+/g, " ")
    .toLocaleLowerCase();
}
function matchesExistingStore(record) {
  return (
    record.id === existingStore.account &&
    canonicalIdentifier(record.code) ===
      canonicalIdentifier(existingStore.code) &&
    normalizedName(record.name) === normalizedName(existingStore.name)
  );
}
function collision(record, records) {
  const code = canonicalIdentifier(record.code);
  const name = normalizedName(record.name);
  if (!code || !name) return "主体名称或证件号无效，请人工核对";
  const ownReservations = record.reservedIdentities || [];
  if (
    ownReservations.length &&
    !ownReservations.some(
      (item) =>
        canonicalIdentifier(item.code) === code &&
        normalizedName(item.name) === name,
    )
  )
    return "申请主体与本账号历史绑定不一致，请人工核对";
  if (record.id === existingStore.account) {
    if (!matchesExistingStore(record))
      return "申请主体名称或证件号与历史门店档案不一致，请人工核对";
    // A competing pending claim does not displace the verified existing store.
    // A conflicting historical binding does require manual resolution.
    if (
      records.some(
        (other) =>
          other.id !== record.id &&
          (other.reservedIdentities || []).some(
            (item) => canonicalIdentifier(item.code) === code,
          ),
      )
    )
      return "证件号与其他账号的历史绑定冲突，请人工核对";
    return "";
  }
  if (code === canonicalIdentifier(existingStore.code))
    return "证件号与已有门店档案冲突，请人工核对";
  if (name === normalizedName(existingStore.name))
    return "主体名称与已有门店同名，请人工核对";
  for (const other of records) {
    if (other.id === record.id) continue;
    const identities = [
      { name: other.name, code: other.code },
      ...(other.reservedIdentities || []),
    ];
    if (identities.some((item) => canonicalIdentifier(item.code) === code))
      return "证件号与其他申请或历史绑定冲突，请人工核对";
    if (identities.some((item) => normalizedName(item.name) === name))
      return "主体名称与其他申请或历史绑定同名，请人工核对";
  }
  return "";
}
function qualification(record) {
  if (record.status === "approved") return `${tiers[record.kind]}资格有效`;
  if (record.status === "expired" || record.status === "suspended")
    return "进货资格不可用，仍可按零售价自用";
  return "审核期间可按零售价自用";
}
function protectedMaterial(record, actor) {
  if (!record || !record.document) return false;
  if (actor === "customer") return !!customerId() && customerId() === record.id;
  if (actor === "staff") return staffRole() === "reviewer";
  return false;
}
