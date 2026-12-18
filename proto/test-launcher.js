const scenarioKey = "cocoflash-test-scenario-v1";
const fields = ["account", "lockMode", "inventory", "priceChange"];
let initial = {};
try {
  initial = JSON.parse(localStorage.getItem(scenarioKey)) || {};
} catch {
  initial = {};
}
for (const name of fields) {
  const element = document.getElementById(name);
  if (name === "priceChange") element.checked = !!initial[name];
  else if (initial[name]) element.value = initial[name];
}
const freightInput = document.getElementById("freight");
const storedFreight =
  Number.isSafeInteger(initial.freightFen) && initial.freightFen >= 0
    ? initial.freightFen
    : 800;
freightInput.value = (storedFreight / 100).toFixed(2);
function saveScenario() {
  const text = freightInput.value.trim();
  if (!/^\d+(?:\.\d{1,2})?$/.test(text)) {
    document.getElementById("status").textContent =
      "测试运费请输入非负金额，最多两位小数；原设置未改变。";
    freightInput.focus();
    return false;
  }
  const [whole, decimals = ""] = text.split(".");
  const freightFen = Number(whole) * 100 + Number(decimals.padEnd(2, "0"));
  if (!Number.isSafeInteger(freightFen) || freightFen > 2147483647) {
    document.getElementById("status").textContent =
      "测试运费超出范围；原设置未改变。";
    freightInput.focus();
    return false;
  }
  const scenario = Object.fromEntries(
    fields.map((name) => {
      const element = document.getElementById(name);
      return [name, name === "priceChange" ? element.checked : element.value];
    }),
  );
  scenario.freightFen = freightFen;
  localStorage.setItem(scenarioKey, JSON.stringify(scenario));
  freightInput.value = (freightFen / 100).toFixed(2);
  return true;
}
document.getElementById("start").addEventListener("click", () => {
  if (!saveScenario()) return;
  sessionStorage.removeItem("cocoflash-checkout-demo-v1");
  location.href = "customer.html";
});
document.getElementById("update").addEventListener("click", () => {
  if (!saveScenario()) return;
  document.getElementById("status").textContent =
    "测试条件已更新。回到原顾客页并重新打开结算或查询结果；账号身份不会改变。";
});
