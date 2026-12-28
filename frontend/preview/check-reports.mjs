// Uses the same in-memory preview as check-flows. Never log workbook rows or submit a real import.
import { chromium } from "playwright";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { unzipSync, strFromU8 } from "fflate";
const browser = await chromium.launch();
try {
  const page = await browser.newPage({ viewport: { width: 1366, height: 850 } });
  page.setDefaultTimeout(4500);
  const failures = [];
  page.on("pageerror", (err) => {
    console.log(err.message);
    failures.push(err.message);
  });
  page.on("response", async (r) => {
    if (!r.ok()) console.error(r.status(), r.url(), (await r.text()).slice(0, 100));
  });
  page.on("request", (req) => {
    if (req.url().includes("/api/")) failures.push(req.url());
  });
  const center = page.locator(".data-center");
  const button = (name, root = center) => root.getByRole("button", { name, exact: true });
  const go = (name, root) => button(name, root).click();
  const field = (name) => page.getByLabel(name, { exact: true });
  const open = async (name) => {
    await go(name);
    await center.locator(".export-workspace").waitFor();
  };
  const back = () => go("返回上一级");
  const dialog = page.locator("dialog[open]").last();
  const download = async () => {
    const [event] = await Promise.all([page.waitForEvent("download"), go("导出 Excel")]);
    const file = unzipSync(await readFile(await event.path()));
    const xml = strFromU8(file["xl/worksheets/sheet1.xml"]);
    assert.match(xml, /<sheetData>/);
    return xml;
  };
  await page.goto("http://127.0.0.1:8080/?view=data");
  await go("数据导出");
  const catalog = {
    值班管理: ["周台账", "月台账", "学期台账", "值班明细表", "值班时长统计"],
    培训管理: ["单场培训名单", "学期培训台账", "培训时长统计"],
    成员管理: ["成员名册", "技能考核表"],
    综合统计: ["成员综合统计表"],
    排班管理: ["整周排班表", "个人排班统计"],
    维修管理: ["维修记录表"],
    系统管理: ["操作日志"],
  };
  let tested = 0;
  for (const [category, names] of Object.entries(catalog)) {
    await go(category);
    for (const name of names) {
      console.log("checking", name);
      if (names.length > 1) await open(name);
      await center.getByRole("heading", { name, exact: true }).waitFor();
      if (name === "操作日志") {
        await go("生成预览");
        await go("模拟验证并继续", dialog);
      }
      await center.locator(".result-toolbar h3 small").waitFor();
      await download();
      if (["成员名册", "成员综合统计表"].includes(name)) {
        const role = center.locator(".filter").filter({ hasText: "全部身份" });
        const grade = center.locator(".filter").filter({ hasText: "全部年级" });
        const trigger = role.getByRole("button", { name: /^身份/ });
        const positions = () =>
          center
            .locator(".config > *, .result")
            .evaluateAll((nodes) => nodes.map((el) => [el.offsetLeft, el.offsetTop, el.offsetWidth]));
        const start = await positions();
        await trigger.click();
        assert.deepEqual(await positions(), start);
        await role.getByText("部长", { exact: true }).click();
        if (name === "成员综合统计表") await role.getByText("成员", { exact: true }).click();
        await center.locator(".result-toolbar h3 small").waitFor();
        assert.equal(await role.getByRole("checkbox", { checked: true }).count(), 1);
        assert.match(await trigger.innerText(), /部长/);
        assert.deepEqual(await positions(), start);
        await page.keyboard.press("Escape");
        assert.equal(await trigger.getAttribute("aria-expanded"), "false");
        const xml = await download();
        if (name === "成员名册") assert.match(xml, /部长/);
        await grade.locator(".trigger").click();
        assert.deepEqual(await positions(), start);
        await grade.getByRole("checkbox").first().check();
        await center.locator(".result-toolbar h3 small").waitFor();
        await trigger.click();
        assert.equal(await grade.locator(".trigger").getAttribute("aria-expanded"), "false");
        await center.locator(".result-toolbar h3").click();
        assert.equal(await trigger.getAttribute("aria-expanded"), "false");
      }
      if (await field("导出格式").count()) {
        await field("导出格式").selectOption({ label: "多工作表" });
        const count = name === "月台账" ? 3 : 4;
        await center
          .locator(".tabs button")
          .nth(count - 1)
          .waitFor();
        const [event] = await Promise.all([page.waitForEvent("download"), go("导出 Excel")]);
        const book = unzipSync(await readFile(await event.path()));
        assert.equal(Object.keys(book).filter((k) => /^xl\/worksheets\/sheet[0-9]+\.xml$/.test(k)).length, count);
      }
      if (name === "整周排班表") {
        const [event] = await Promise.all([page.waitForEvent("download"), go("导出图片")]);
        assert.equal((await readFile(await event.path())).toString("ascii", 1, 4), "PNG");
        await page.evaluate(() => {
          window.printCalls = 0;
          const add = document.body.append.bind(document.body);
          document.body.append = (...nodes) => {
            add(...nodes);
            for (const node of nodes)
              if (node instanceof HTMLIFrameElement) node.contentWindow.print = () => window.printCalls++;
          };
        });
        await go("打印");
        await page.waitForFunction(() => window.printCalls === 1);
        await page.evaluate(() => {
          delete document.body.append;
        });
      }
      tested++;
      await back();
    }
    if (names.length > 1) await back();
  }
  assert.equal(tested, 15);
  console.log("15 built-ins: preview / workbook OK");
  await open("自定义导出");
  await field("数据来源").selectOption("stats");
  await go("添加条件");
  await field("筛选字段").selectOption("attendanceHours");
  await field("判断方式").selectOption("lt");
  await field("值班时长筛选值").fill("10");
  await go("添加排序");
  await field("排序字段").selectOption("attendanceHours");
  await page.getByText("列顺序与表头", { exact: true }).click();
  await go("上移姓名");
  await field("姓名表头").fill("成员姓名");
  await page.getByText("文件设置", { exact: true }).click();
  await field("显示合计行").check();
  await field("显示序号").uncheck();
  await center.locator("tbody tr").first().waitFor();
  assert.equal(await center.locator("thead th").first().innerText(), "成员姓名");
  const cells = await center
    .locator("tbody tr")
    .evaluateAll((rows) => rows.map((row) => Number(row.cells[4].innerText)));
  assert.ok(cells.length > 0 && cells.every((h, i) => h < 10 && (!i || h >= cells[i - 1])));
  assert.match(await download(), /成员姓名/);
  const widths = [
    [1366, 850, 1],
    [1024, 768, 1],
    [768, 1024, 1],
    [390, 844, 1],
    [320, 740, 1],
    [1280, 820, 1.25],
    [1440, 960, 1.5],
  ];
  for (const [index, [width, height, zoom]] of widths.entries()) {
    await page.setViewportSize({ width: 1366, height: 850 });
    await page
      .locator("#web-themes button")
      .nth(index)
      .evaluate((el) => el.click());
    await page.setViewportSize({ width, height });
    await page.evaluate((z) => {
      document.body.style.zoom = z;
    }, zoom);
    await page.waitForTimeout(120);
    const bad = await page.evaluate(() =>
      [
        ...document.querySelectorAll(
          "main,.page-body,.work,.web-card,.bar,.rules,.rule,.config,.result,.order-row,.sort",
        ),
      ]
        .filter((el) => el.scrollWidth > el.clientWidth + 2)
        .map((el) => [el.className, el.scrollWidth, el.clientWidth]),
    );
    assert.deepEqual(bad, [], "layout " + width + " " + JSON.stringify(bad));
  }
  await page.evaluate(() => {
    document.body.style.zoom = 1;
  });
  await page.setViewportSize({ width: 1280, height: 800 });
  await go("保存为模板");
  await field("模板名称").fill("验收模板");
  await dialog.getByRole("combobox", { name: "可见范围" }).selectOption({ label: "协会 · 会长和管理员共享" });
  await go("保存", dialog);
  await open("验收模板");
  assert.equal(await field("值班时长筛选值").inputValue(), "10");
  await go("更新模板");
  await field("模板名称").fill("更新验收模板");
  await go("保存", dialog);
  await open("更新验收模板");
  await go("另存为");
  await field("模板名称").fill("个人验收模板");
  await dialog.getByRole("combobox", { name: "可见范围" }).selectOption({ index: 0 });
  await go("保存", dialog);
  await button("个人验收模板").waitFor();
  await page.locator(".view select").first().selectOption("PRESIDENT");
  await go("数据导出");
  await go("协会模板");
  await button("更新验收模板").waitFor();
  assert.equal(await button("个人验收模板").count(), 0);
  await go("管理模板");
  await go("删除更新验收模板");
  await go("删除", dialog);
  await button("更新验收模板").waitFor({ state: "detached" });
  assert.deepEqual(failures, []);
  console.log("filters / order / alias / totals / 7 layouts / template lifecycle OK");
} finally {
  await browser.close();
}
