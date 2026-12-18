document.querySelector("#open").addEventListener("click", () => {
  sessionStorage.setItem(
    "cocoflash-operations-mode",
    document.querySelector("#mode").value,
  );
  location.href = "index.html";
});
