// Device switches: show the same screen on another platform.
document.querySelectorAll(".feature").forEach((section) => {
  const tabs = [...section.querySelectorAll(".switch button")];
  const screen = section.querySelector(".screen");
  const img = screen && screen.querySelector("img");
  if (!img) return;

  const show = (tab) => {
    if (tab.getAttribute("aria-pressed") === "true") return;
    tabs.forEach((t) => t.setAttribute("aria-pressed", String(t === tab)));
    const next = new Image();
    next.src = tab.dataset.src;
    screen.classList.add("swapping");
    const swap = () => {
      img.src = next.src;
      img.width = next.naturalWidth;
      img.height = next.naturalHeight;
      img.alt = tab.dataset.alt || section.querySelector("h2").textContent.replace(/\.$/, "") + " on " + tab.textContent;
      screen.dataset.shape = tab.dataset.shape;
      requestAnimationFrame(() => screen.classList.remove("swapping"));
    };
    next.decode().then(swap, swap);
  };

  tabs.forEach((tab) => tab.addEventListener("click", () => show(tab)));
});

// GitHub stars next to the GitHub link; left out when the API does not answer.
fetch("https://api.github.com/repos/sweebee/tender")
  .then((r) => (r.ok ? r.json() : null))
  .then((repo) => {
    const el = document.querySelector("[data-stars]");
    if (!el || !repo || typeof repo.stargazers_count !== "number") return;
    el.textContent = repo.stargazers_count.toLocaleString("en");
    el.setAttribute("aria-label", repo.stargazers_count + " stars");
    el.hidden = false;
  })
  .catch(() => {});
