document.querySelector("#customer").addEventListener("click", () => {
  sessionStorage.setItem(ACCOUNT_KEY, document.querySelector("#account").value);
  location.href = "customer.html";
});
document.querySelector("#staff-entry").addEventListener("click", () => {
  sessionStorage.setItem(STAFF_KEY, document.querySelector("#staff").value);
  location.href = "staff.html";
});
document.querySelector("#reset").addEventListener("click", () => {
  saveRecords(structuredClone(samples));
  document.querySelector("#message").textContent = "本地示例已重置。";
});
