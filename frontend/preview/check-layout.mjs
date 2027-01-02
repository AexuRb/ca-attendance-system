import { chromium } from "playwright";
import assert from "node:assert/strict";
const browser = await chromium.launch();
const failures = [];
const base = "http://127.0.0.1:8080/";
const pages =
  "overview reviews announcements kiosks attendance statistics schedules members skills repairs training settings devices data backup logs maintenance profile my_duty my_training my_details account notices preferences security about login pair first expired denied unavailable failure occupied suspended outdated unassigned station station&device=portable".split(
    " ",
  );
const widths = [
  [1366, 850, 1],
  [1024, 768, 1],
  [768, 1024, 1],
  [390, 844, 1],
  [320, 720, 1],
  [1280, 820, 1.25],
  [1440, 960, 1.5],
];
let count = 0;
try {
  const p = await browser.newPage();
  p.on("pageerror", (err) => failures.push(err.message));
  p.on("request", (r) => {
    if (!r.url().startsWith(base) || r.url().includes("/api/")) failures.push(r.url());
  });
  for (const view of pages) {
    const role =
      view === "skills" ? "minister" : pages.indexOf(view) >= pages.indexOf("profile") && pages.indexOf(view) < pages.indexOf("login") ? "member" : "admin";
    await p.setViewportSize({ width: 1366, height: 850 });
    await p.goto(base + "?view=" + view + "&role=" + role);
    const heading = await p.locator("h1").first().textContent({ timeout: 2500 });
    if (
      !heading ||
      (await p
        .locator("body")
        .innerText()
        .then((t) => t.includes("无法访问该页面") || t.includes("框架预览")))
    )
      failures.push(view + " missing");
    const palettes = await p.locator("#web-themes button").count();
    if (pages.indexOf(view) < pages.indexOf("login") && palettes !== 7) failures.push(view + " no palettes");
    for (let i = 0; i < widths.length; i++) {
      const [width, height, zoom] = widths[i];
      if (palettes) {
        await p.setViewportSize({ width: 1366, height: 850 });
        await p
          .locator("#web-themes button")
          .nth(i)
          .evaluate((el) => el.click());
        const appearance = await p.locator("html").getAttribute("data-palette");
        if (appearance !== ["mist", "sand", "sky", "pine", "violet", "graphite", "rose"][i])
          failures.push(view + " theme " + appearance);
      }
      await p.setViewportSize({ width, height });
      const bad = await p.evaluate(async (zoom) => {
        document.body.style.zoom = zoom;
        await new Promise((ok) => requestAnimationFrame(() => requestAnimationFrame(ok)));
        return [
          ...document.querySelectorAll(
            "body,main,.page-body,.work,.web-card,.bar,.tools,.metrics,.fields,.page-heading,.gate-wrap,.personal-tabs,.panels,.schedule-focus-workspace,.orders,.entry-hall",
          ),
        ]
          .filter((el) => el.clientWidth && el.scrollWidth > el.clientWidth + 3)
          .map((el) => [el.className, el.scrollWidth - el.clientWidth]);
      }, zoom);
      if (bad.length) failures.push([view, width, zoom, bad]);
      count++;
    }
  }
  console.log("Checked", count, "layouts.", failures.length, "failures", JSON.stringify(failures.slice(0, 20)));
  assert.equal(failures.length, 0);
} finally {
  await browser.close();
}
