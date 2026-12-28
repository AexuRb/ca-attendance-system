import { chromium } from "playwright";
import assert from "node:assert/strict";
const b = await chromium.launch();
try {
  async function run(view, test) {
    if (process.argv[2] && process.argv[2] !== view) return;
    const context = await b.newContext({ viewport: { width: 1280, height: 800 } });
    const p = await context.newPage();
    const errors = [];
    p.on("pageerror", (e) => errors.push(e.message));
    p.on("request", (r) => {
      if (!r.url().startsWith("http://127.0.0.1:8080/") || r.url().includes("/api/")) errors.push(r.url());
    });
    p.setDefaultTimeout(5000);
    const btn = (name, root = p) => root.getByRole("button", { name, exact: true });
    const nav = p.locator(".sidebar nav");
    const role = p.locator(".view select");
    const title = async (text) => assert.equal(await p.locator("h1").innerText(), text);
    const size = async (width, height) => {
      await p.setViewportSize({ width, height });
      await p.waitForTimeout(90);
    };
    const click = async (t, r = p) => btn(t, r).click();
    const jump = async (t) => click(t, nav);
    const dialog = p.locator("dialog[open]").last();
    const field = (t, r = p) => r.getByLabel(t, { exact: true });
    const fill = async (t, v, r = p) => field(t, r).fill(v);
    const sel = async (t, v, r = p) => r.getByRole("combobox", { name: t, exact: true }).selectOption(v);
    const txt = async (el, re) => assert.match(await el.innerText(), re);
    const rows = p.locator("tbody tr");
    const clean = async () => assert.equal(await p.locator("dialog[open]").count(), 0);
    const overflow = async () =>
      assert.deepEqual(
        await p.evaluate(() =>
          [...document.querySelectorAll("body,main,.page-body,.work,.web-card,.bar,.tools,dialog[open]")]
            .filter((el) => el.scrollWidth > el.clientWidth + 2)
            .map((el) => [el.className, el.scrollWidth, el.clientWidth]),
        ),
        [],
      );
    await p.goto("http://127.0.0.1:8080/?view=" + view);
    await test({
      p,
      assert,
      btn,
      nav,
      role,
      title,
      size,
      click,
      jump,
      dialog,
      field,
      fill,
      sel,
      txt,
      rows,
      clean,
      overflow,
    });
    assert.deepEqual(errors, []);
    await context.close();
  }
  await run("overview", async ({ p, assert, btn, nav, role, title, size, click, jump, txt }) => {
    await title("今日概览");
    await txt(p.locator(".announcements .featured"), /本周值班与维修服务安排[\s\S]*工作日/);
    await txt(p.locator(".agenda"), /本周安排/);
    const menu = async () => nav.locator(".nav-item").allInnerTexts();
    for (const [key, num] of [
      ["ADMIN", 16],
      ["PRESIDENT", 14],
      ["MINISTER", 7],
    ]) {
      await role.selectOption(key);
      const items = await menu();
      assert.equal(items.length, num);
      assert.equal(await btn("系统维护", nav).count(), +(key === "ADMIN"));
      assert.equal(await btn("操作日志", nav).count(), +(key === "ADMIN"));
      assert.equal(await btn("技能考核", nav).count(), +(key === "MINISTER"));
    }
    await role.selectOption("ADMIN");
    assert.equal(await p.locator(".agenda .date").count(), 7);
    await p.locator(".agenda .event.training").filter({ hasText: "系统安装与维护" }).click();
    await txt(p.locator(".course-details"), /系统安装与维护/);
    await jump("今日概览");
    await click("全部", p.locator(".home"));
    await txt(p.locator(".page-body"), /培训登记提醒/);
    await click("返回管理后台");
    await title("今日概览");
    await role.selectOption("MEMBER");
    await title("个人首页");
    assert.equal(await btn("返回管理后台").count(), 0);
    await p.locator(".metrics button").first().click();
    await title("我的值班");
    await txt(p.locator(".page-body"), /自动通过|已通过/);
    assert.doesNotMatch(await p.locator(".page-body").innerText(), /沈知夏|李华/);
    assert.equal(await btn("编辑").count(), 0);
    await size(390, 844);
    assert.equal(await btn("更多").count(), 0);
    await click("首页");
    await txt(p.locator(".personal-home"), /技能考核/);
    await click("我的");
    await title("我的");
    assert.equal(await btn("返回管理后台").count(), 0);
    await click("个人资料");
    assert.doesNotMatch(await p.locator(".personal-work").innerText(), /技能考核/);
    await click("返回我的");
    await click("公告");
    await title("协会公告");
    await p.goto("http://127.0.0.1:8080/?view=logs&role=president");
    await txt(p.locator(".gate"), /没有访问权限/);
    await p.goto("http://127.0.0.1:8080/?view=login");
    assert.doesNotMatch(await p.locator("body").innerText(), /培训登记提醒|协会公告|本周值班与维修服务安排/);
    console.log("homes and roles OK");
  });
  await run(
    "members",
    async ({
      p,
      assert,
      btn,
      role,
      title,
      size,
      click,
      jump,
      dialog,
      field,
      fill,
      sel,
      txt,
      rows,
      clean,
      overflow,
    }) => {
      await title("成员名册");
      await overflow();
      const add = btn("新增成员");
      assert.equal(await add.count(), 1);
      assert.ok(await btn("新增成员", p.locator(".page-heading")).isVisible());
      await size(390, 844);
      assert.equal(await add.count(), 1);
      assert.ok(await btn("新增成员", p.locator(".page-body")).isVisible());
      await p.locator(".page-body").evaluate(el => Promise.all(el.getAnimations().map(a => a.finished)));
      const firstRow = await rows.first().boundingBox();
      await rows.first().locator("input").check();
      assert.equal((await rows.first().boundingBox()).y, firstRow.y);
      await click("取消选择");
      await rows.first().locator(".contact").click();
      await txt(dialog, /管理成员/);
      await click("关闭", dialog);
      await size(1280, 800);
      await click("新增成员");
      await fill("姓名", "测试成员");
      await fill("学号", "990000204001");
      await click("保存修改");
      await txt(dialog, /学号已存在/);
      await fill("学号", "999888777666");
      await click("保存修改");
      await clean();
      await rowsReady();
    await txt(rows.first(), /测试成员/);
      await click("管理", rows.first());
      await fill("姓名", "新名字");
      await click("取消");
      await click("继续编辑");
      assert.equal(await field("姓名").inputValue(), "新名字");
      await click("保存修改");
      await clean();
      await fill("搜索成员", "新名字");
      await click("重置");
      assert.equal(await rows.count(), 10);
      await role.selectOption("PRESIDENT");
      assert.equal(await p.locator('select[aria-label="角色"] option[value=ADMIN]').count(), 0);
      await click("管理", rows.first());
      assert.equal(await btn("重置密码").count(), 0);
      await click("取消");
      await size(360, 700);
      await overflow();
      await role.selectOption("MINISTER");
      await size(1280, 800);
      await jump("技能考核");
      await click("登记考核", rows.first());
      await sel("拆机考核", "PASSED", dialog);
      await click("保存修改");
      await clean();
      await txt(rows.first(), /已通过/);
      console.log("people ok");
    },
  );
  await run(
    "training",
    async ({ p, assert, btn, title, size, click, jump, dialog, fill, txt, rows, clean, overflow }) => {
      await title("培训记录");
      await overflow();
      await click("新建培训");
      await fill("培训标题", "预览测试课程");
      await fill("开始时间", "14:00");
      await fill("结束时间", "16:00");
      await click("保存");
      await clean();
      await txt(p.locator(".course-details"), /预览测试课程/);
      await click("补录成员");
      await fill("选择成员", "林悦");
      await dialog.locator(".matches button").first().click();
      await click("保存", dialog);
      await clean();
      await txt(rows.first(), /林悦/);
      await click("2 小时", rows.first());
      await fill("个人时长", "1.5");
      await jump("签到台管理");
      await click("取消", dialog);
      await click("保存", rows.first());
      await click("修改统一时长");
      await txt(dialog, /覆盖本场 1 人/);
      await fill("时长（小时）", "3");
      await click("确认覆盖");
      await txt(rows.first(), /3 小时/);
      await jump("签到台管理");
      await click("培训", p.locator(".station").first());
      await dialog.locator("select").selectOption({ label: "预览测试课程" });
      await click("确认切换");
      await btn("预览现场签到台").first().click();
      await txt(p.locator(".training-info"), /3 小时/);
      await fill("学号或姓名", "林悦");
      await click("继续");
      await txt(p.locator(".entry-state"), /本场已登记/);
      await click("返回");
      await fill("学号或姓名", "李华");
      await click("继续");
      await p.locator(".choice-list button").first().click();
      await click("确认培训登记");
      await p.keyboard.press("Enter");
      await click("登录");
      await click("返回后台预览");
      await jump("培训记录");
      await p.locator(".course-link").filter({ hasText: "预览测试课程" }).click();
      assert.equal(await rows.count(), 2);
      await txt(rows.first(), /3 小时/);
      await click("删除培训");
      await txt(dialog, /2 条参与记录[\s\S]*6 小时/);
      await click("取消", dialog);
      assert.equal(await rows.count(), 2);
      await click("删除培训");
      await click("确认", dialog);
      assert.equal(await p.locator(".course-link").filter({ hasText: "预览测试课程" }).count(), 0);
      assert.equal(await btn("已归档").count(), 0);
      await jump("签到台管理");
      await txt(p.locator(".station").first(), /待配置/);
      await jump("培训记录");
      await size(360, 740);
      await overflow();
      await p.locator(".course-link").first().click();
      await overflow();
      await click("返回场次列表");
      console.log("training flow OK");
    },
  );
  await run(
    "schedules",
    async ({ p, assert, btn, role, size, click, jump, dialog, fill, txt, rows, clean, overflow }) => {
      await p.locator(".schedule-week-slot").first().click();
      await click("编辑 周一 14:00 第1组");
      assert.equal(await dialog.getByLabel(/^(标题|地点)$/).count(), 0);
      await fill("备注", "交接钥匙", dialog);
      await click("保存", dialog);
      await txt(p.locator(".schedule-slot-meta").first(), /交接钥匙/);
      await jump("值班记录");
      await click("补录值班");
      await fill("选择成员", "林悦");
      await dialog.locator(".matches button").first().click();
      await fill("签到时间", "2025-01-01T14:00");
      await fill("签退时间", "2025-01-01T15:30");
      await fill("操作原因", "补时");
      await click("保存", dialog);
      await clean();
      await fill("起始日期", "2025-01-01");
      await fill("截止日期", "2025-01-01");
      await txt(rows.first(), /2 小时/);
      await click("编辑", rows.first());
      await fill("签退时间", "2025-01-01T13:30");
      await fill("操作原因", "修正");
      await click("保存", dialog);
      await click("确认覆盖");
      await txt(dialog, /必须晚于/);
      await click("取消", dialog);
      await click("放弃修改");
      await jump("签到审核");
      assert.equal(await p.locator(".work input, .work select").count(), 0);
      await click("详情", rows.first());
      assert.ok(await btn("上一条", dialog).isDisabled());
      const first = await dialog.locator("h3").first().innerText();
      await click("下一条", dialog);
      await txt(dialog, /本页 2 /);
      await click("上一条", dialog);
      assert.equal(await dialog.locator("h3").first().innerText(), first);
      await p.keyboard.press("Escape");
      await clean();
      await btn("驳回签到").first().click();
      await click("确认", dialog);
      await txt(dialog, /填写原因/);
      await fill("驳回原因", "信息有误");
      await click("确认", dialog);
      const remaining = Number((await p.locator(".work h2 small").innerText()).split(" ")[0]);
      await click("全部通过");
      await txt(dialog, new RegExp("确认通过全部 " + remaining + " 条记录"));
      await click("确认", dialog);
      assert.equal(await rows.count(), 0);
      await role.selectOption("MINISTER");
      await jump("值班记录");
      assert.equal(await btn("补录值班").count(), 0);
      await size(360, 740);
      await overflow();
      await size(1280, 800);
      await jump("排班管理");
      assert.equal(await btn("按日编辑").count(), 0);
      assert.equal(await btn("新增排班").count(), 0);
      assert.equal(await p.locator(".schedule-week-matrix button").count(), 0);
      await size(320, 700);
      await overflow();
      console.log("schedule records review ok");
    },
  );
  await run("announcements", async ({ p, assert, btn, role, size, click, dialog, field, fill, txt, overflow }) => {
    await click("写公告");
    await fill("公告标题", "预览联动");
    await fill("正文", "说明");
    assert.equal(await field("同时在登录页公开展示").count(), 0);
    await click("发布", dialog);
    await click("确认", dialog);
    await click("预览联动");
    await txt(dialog, /说明/);
    await click("关闭", dialog);
    await click("撤回", p.locator(".notice-row").first());
    await click("确认", dialog);
    await txt(p.locator(".notice-row").first(), /已撤回/);
    await role.selectOption("PRESIDENT");
    assert.equal(await btn("永久删除").count(), 0);
    await size(360, 740);
    await overflow();
    console.log("notices OK");
  });
  await run("repairs", async ({ p, assert, btn, role, title, size, click, dialog, fill, txt, clean, overflow }) => {
    await click("接修登记");
    await fill("联系人", "送修样例");
    await fill("故障描述", "风扇不转");
    await click("保存", dialog);
    await clean();
    const order = p.locator(".orders article").first();
    await click("维修协议", order);
    await p
      .frameLocator("iframe")
      .getByText(/送修样例/)
      .first()
      .waitFor();
    await p.locator("iframe").evaluate((f) => (f.contentWindow.print = () => (f.title = "已打印")));
    await click("打印协议");
    assert.equal(await p.locator("iframe").getAttribute("title"), "已打印");
    await click("关闭", dialog);
    const [download] = await Promise.all([p.waitForEvent("download"), click("导出结果")]);
    assert.match(download.suggestedFilename(), /xlsx$/);
    const number = await order.locator(".badge").first().innerText();
    assert.equal(await btn("回收站").count(), 0);
    await click("永久删除", order);
    await click("确认", dialog);
    await txt(dialog, /编号不匹配/);
    assert.equal(await p.locator(".orders article").filter({ hasText: number }).count(), 1);
    await dialog.locator("input").fill(number);
    await click("确认", dialog);
    await click("模拟验证并继续", dialog);
    await clean();
    assert.equal(await p.locator(".orders article").filter({ hasText: number }).count(), 0);
    await role.selectOption("PRESIDENT");
    assert.equal(await btn("永久删除").count(), 0);
    await role.selectOption("MINISTER");
    assert.equal(await btn("回收站").count(), 0);
    assert.equal(await btn("导出结果").count(), 0);
    await size(360, 760);
    await overflow();
    console.log("repair OK");
  });
  await run("statistics", async ({ p, assert, role, size, click, jump, dialog, fill, txt, rows, overflow }) => {
    await fill("姓名或学号", "林悦");
    await txt(rows.first(), /林悦/);
    const v = await p.locator(".metric-item").first().innerText();
    await jump("培训记录");
    await p.locator(".course-link").filter({ hasText: "电脑拆装基础" }).click();
    await click("补录成员");
    await fill("选择成员", "林悦");
    await dialog.locator(".matches button").first().click();
    await click("保存", dialog);
    await jump("数据统计");
    await fill("姓名或学号", "林悦");
    assert.notEqual(await p.locator(".metric-item").first().innerText(), v);
    await click("明细", rows.first());
    await txt(dialog, /电脑拆装基础/);
    await click("关闭", dialog);
    await click("每日明细");
    await role.selectOption("MINISTER");
    await Promise.all([p.waitForEvent("download"), click("导出本期标准统计")]);
    await size(320, 740);
    await overflow();
    console.log("stats OK");
  });
  await run("data", async ({ p, assert, btn, role, size, click, dialog, field, fill, txt, rows, overflow }) => {
    const { unzipSync, strFromU8, strToU8, zipSync } = await import("fflate");
    const fs = await import("node:fs/promises");
    const file = async (name) => {
      const [event] = await Promise.all([p.waitForEvent("download"), click(name)]);
      return unzipSync(await fs.readFile(await event.path()));
    };
    const center = p.locator(".data-center");
    const choose = (label) => click(label, center);
    await choose("成员名册");
    const xls = await file("下载模板");
    const xml = "xl/worksheets/sheet1.xml";
    const original = strFromU8(xls[xml]);
    async function upload(data) {
      const rows = data
        .map(
          (cells, i) =>
            '<row r="' +
            (i + 2) +
            '">' +
            cells.map((c) => '<c t="inlineStr"><is><t>' + c + "</t></is></c>").join("") +
            "</row>",
        )
        .join("");
      xls[xml] = strToU8(original.replace("</sheetData>", rows + "</sheetData>"));
      await field("选择工作簿").setInputFiles({
        name: "成员.xlsx",
        mimeType: "application/octet-stream",
        buffer: Buffer.from(zipSync(xls)),
      });
      await click("校验文件");
      await rowsReady();
    }
    const rowsReady = () => rows.first().waitFor();
    await upload([
      ["99112233", "测试成员"],
      ["99112233", "另一个"],
    ]);
    assert.ok(await btn("确认导入").isDisabled());
    await upload([["99112233", "测试成员"]]);
    await click("确认导入");
    await click("导入", dialog);
    await choose("数据导出");
    await choose("成员管理");
    await choose("成员名册");
    await fill("关键词", "测试成员");
    const direct = await file("导出 Excel");
    assert.match(strFromU8(direct[xml]), /99112233/);
    await rowsReady();
    await txt(rows.first(), /测试成员/);
    const output = await file("导出 Excel");
    assert.equal(strFromU8(output[xml]), strFromU8(direct[xml]));
    await choose("返回上一级");
    await choose("返回上一级");
    await choose("自定义导出");
    await field("数据来源").selectOption("training");
    await field("统计方式").selectOption("session");
    await rowsReady();
    await txt(rows.first(), /电脑拆装基础/);
    await choose("返回上一级");
    await choose("值班管理");
    await choose("周台账");
    await size(320, 740);
    await overflow();
    await size(1280, 800);
    await role.selectOption("PRESIDENT");
    await choose("数据导出");
    assert.equal(await btn("操作日志", center).count(), 0);
    assert.equal(await btn("系统管理",center).count(),0);
    await choose("自定义导出");
    assert.equal(await p.getByText("最近登录", { exact: true }).count(), 0);
    await fill("关键词", "990000204015");
    await p.getByText("当前条件下没有数据",{exact:true}).waitFor();
    assert.equal(await rows.count(), 0);
    console.log("import/export OK");
  });
  await run("backup", async ({ p, assert, btn, role, size, click, jump, dialog, field, txt, rows, overflow }) => {
    await click("创建备份");
    await role.selectOption("PRESIDENT");
    await txt(rows.first(), /手动备份/);
    assert.equal(await btn("恢复").count(), 0);
    assert.equal(await btn("系统维护").count(), 0);
    await role.selectOption("ADMIN");
    await click("下载", rows.first());
    await click("模拟验证并继续");
    await Promise.all([p.waitForEvent("download"), click("确认下载")]);
    await jump("系统维护");
    await click("检查预览数据");
    await txt(p.locator(".work .web-card").first(), /0 处/);
    await click("维护策略");
    await field("开启维护，暂停业务写入和现场登记").check();
    await click("保存策略");
    await click("确认", dialog);
    await jump("公告管理");
    await btn("撤回").first().click();
    await click("确认", dialog);
    await txt(dialog, /系统维护中/);
    await click("取消", dialog);
    await jump("系统维护");
    await click("维护策略");
    await field("开启维护，暂停业务写入和现场登记").uncheck();
    await click("保存策略");
    await click("确认", dialog);
    await click("会话管理");
    await btn("撤销登录").nth(1).click();
    await click("确认", dialog);
    await jump("操作日志");
    await txt(rows.first(), /撤销登录/);
    await size(320, 730);
    await overflow();
    console.log("admin OK");
  });
  await run("login", async ({ p, assert, btn, title, click, jump, dialog, fill, sel, txt }) => {
    assert.equal(await p.locator("input[type=password]").count(), 0);
    await click("忘记密码");
    await click("知道了");
    await sel("预览身份", "MEMBER");
    await sel("登录场景", "first");
    await click("进入预览");
    await sel("改密场景", "different");
    await click("模拟修改密码");
    await txt(p.locator(".single"), /不一致/);
    await sel("改密场景", "pass");
    await click("模拟修改密码");
    await click("确认修改", dialog);
    await click("进入预览");
    await title("个人首页");
    await jump("个人资料");
    await fill("手机号", "123");
    await click("保存资料");
    await txt(p.locator(".personal-work"), /11 位/);
    await jump("我的培训");
    await click("取消", dialog);
    await fill("手机号", "");
    await fill("学院", "示例学院");
    await click("保存资料");
    await jump("我的培训");
    await click("详情", p.locator("article").first());
    await click("关闭", dialog);
    await jump("个性化设置");
    await click("雾紫", p.locator(".preferences"));
    await sel("界面动效", "off");
    assert.equal(await p.locator("html").getAttribute("data-preview-motion"), "off");
    await jump("账号安全");
    assert.ok(await btn("退出其他设备").isDisabled());
    await click("退出登录");
    await click("退出", dialog);
    await click("设备授权");
    await p.locator(".pair-code").waitFor();
    await click("以管理员预览审批");
    await title("设备管理");
    console.log("login personal pair OK");
  });
  await run("devices", async ({ p, click, jump, dialog, fill, txt, rows, clean }) => {
    await click("授权新设备");
    await fill("输入申请设备上的六位配对码", "246810");
    await click("核对申请");
    await dialog.locator("select").last().selectOption("portable");
    await click("确认替换");
    await clean();
    await jump("签到台管理");
    await txt(p.locator(".station").filter({ hasText: "活动室电脑" }), /待配置|尚未配置|未配置/);
    await jump("备份与恢复");
    await click("创建备份");
    await click("恢复", rows.first());
    await click("模拟验证并继续");
    await fill("输入“恢复”确认", "恢复");
    await click("确认恢复");
    await txt(p.locator(".gate"), /预览快照已恢复/);
    await click("进入预览");
    await jump("设备管理");
    await txt(p.locator(".page-body"), /暂无|没有|0 台|0 \/ 2/);
    console.log("pair approval + restore OK");
  });
  await run("station", async ({ p, assert, btn, click, field, fill }) => {
    await fill("学号或姓名", "林悦");
    await click("继续");
    await btn("确认签到").waitFor();
    const other = await p.context().newPage();
    other.setDefaultTimeout(3000);
    await other.goto(p.url());
    await click("接管签到台", other);
    await click("确认接管", other);
    await field("学号或姓名", other).waitFor();
    await btn("接管签到台").waitFor();
    assert.doesNotMatch(await p.locator("body").innerText(), /林悦|确认签到/);
    await other.close();
    await click("重试");
    assert.equal(await field("学号或姓名").inputValue(), "");
    console.log("station takeover OK");
  });
  await run("pair", async ({ p, assert, title, click, dialog, field, clean }) => {
    const src = await p.locator("img.qr").getAttribute("src");
    const dataURL = await p.locator("img.qr").evaluate(async (img) => {
      await img.decode();
      const c = document.createElement("canvas");
      c.width = img.naturalWidth;
      c.height = img.naturalHeight;
      c.getContext("2d").drawImage(img, 0, 0);
      return c.toDataURL();
    });
    assert.ok(src.startsWith("data:image/"));
    await click("以管理员预览审批");
    await click("授权新设备");
    await click("扫码授权");
    await dialog
      .locator("input[type=file]")
      .setInputFiles({
        name: "pair.png",
        mimeType: "image/png",
        buffer: Buffer.from(dataURL.split(",")[1], "base64"),
      });
    await field("设备名称").waitFor();
    await dialog.locator("select").last().selectOption("portable");
    await click("确认替换");
    await clean();
    await click("退出登录");
    await click("退出", dialog);
    await click("设备授权");
    await click("查看签到任务");
    await title("等待配置签到任务");
    console.log("QR decode and pending task OK");
  });
  await run("settings", async ({ p, btn, click, field, fill, sel, txt }) => {
    await click("安全设置");
    await field("新密码最短长度").fill("10");
    await click("保存修改");
    await click("确认保存");
    await click("模拟验证并继续");
    await btn("进入预览").waitFor();
    await txt(p.locator(".gate"), /安全设置已更新/);
    await sel("登录场景", "first");
    await click("进入预览");
    await txt(p.locator(".single"), /至少 10 位/);
    console.log("security changes logout OK");
  });
  await run("settings&role=admin", async ({ p, assert, btn, size, click, jump, dialog, field, overflow }) => {
    for (const [i, k] of ["mist", "sand", "sky", "pine", "violet", "graphite", "rose"].entries()) {
      await size(1440, 900);
      await p.goto("http://127.0.0.1:8080/?view=settings");
      await click("外观设置");
      await p.locator(".palette-list button").nth(i).click();
      if (i) {
        await click("应用配色");
        await click("确认保存");
      }
      await p
        .locator("#web-themes button")
        .nth((i + 1) % 7)
        .evaluate((el) => el.click());
      await jump("签到台管理");
      await btn("预览现场签到台").first().click();
      await field("学号或姓名").waitFor();
      assert.equal(await p.locator("html").getAttribute("data-palette"), k);
      await click("登录");
      await click("账号登录", dialog);
      assert.equal(await p.locator("html").getAttribute("data-palette"), k);
      await size(360, 740);
      await overflow();
      await click("设备授权");
      await overflow();
    }
    console.log("public global themes OK");
  });
  await run("members&role=admin", async ({ p, role, title, click, jump, dialog, fill, sel, txt, rows, clean }) => {
    await fill("搜索成员", "990000204009");
    await click("管理", rows.first());
    await click("重置密码", dialog);
    await click("确认重置密码", dialog);
    await click("模拟验证并继续", dialog);
    await clean();
    await role.selectOption("MEMBER");
    await txt(p.locator(".gate"), /首次登录，请修改密码/);
    await click("模拟修改密码");
    await click("确认修改", dialog);
    await click("进入预览");
    await title("个人首页");
    await role.selectOption("ADMIN");
    await jump("成员名册");
    await fill("搜索成员", "990000204009");
    await click("管理", rows.first());
    await sel("账号状态", "DISABLED", dialog);
    await click("保存修改", dialog);
    await click("确认保存成员", dialog);
    await role.selectOption("MEMBER");
    await txt(p.locator(".gate"), /已停用/);
    console.log("role auth lifecycle OK");
  });
} finally {
  await b.close();
}
