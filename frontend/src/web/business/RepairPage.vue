<script setup lang="ts">
import { affairsApi } from "../api/affairs";
import { accountApi } from "../api/access";
import { download } from "../ui/sheet";
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { ref, computed } from "vue";
import {
  Wrench,
  Plus,
  Printer,
  Download,
  FileText,
  ClipboardCheck,
  ChevronDown,
  TriangleAlert,
  ZoomIn,
  ZoomOut,
} from "@lucide/vue";
import { useWorkspace } from "../preview/workspace";
import { agreement, repairForm, repairStates } from "./affairs";
import { inspections, purposes, anomalies, commission, riskHints, type WebRepair as RepairCase } from "./repair/intake";
import type { RepairStatus } from "../../features/repairs/repairTypes";
import { validateRepairForm } from "../../features/repairs/repairForms";
import {
  repairDeviceName,
  repairAgreementLabel,
  repairAgreementFormType,
  repairDateTime,
  maskRepairPhone,
} from "../../features/repairs/repairDisplay";
import { between, contains, message, requireThat, sliced, stamp, usePage } from "../ui/work";
import { excel } from "../ui/sheet";
import RangeFields from "../ui/RangeFields.vue";
import Pager from "../ui/Pager.vue";
import MemberLookup from "../ui/MemberLookup.vue";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import Confirm from "../ui/Confirm.vue";

const w = useWorkspace();
const api = w.server && affairsApi(w.server);
const canEdit = !w.readOnly || !!api;
const busy = ref(false),
  password = ref("");
let requestId = "";
const admin = canEdit && w.role() === "ADMIN",
  manage = w.role() !== "MINISTER";
const tab = ref<RepairStatus>("REPAIRING");
const search = ref(""),
  from = ref(""),
  to = ref("");
const page = usePage(tab, search, from, to);
const rows = computed(() =>
  w.data.repairs.filter(
    (r) =>
      !r.deletedAt &&
      tab.value === r.status &&
      between(r.receivedAt.slice(0, 10), from.value, to.value) &&
      contains(
        search.value,
        r.ownerName,
        r.caseNo,
        r.ownerPhone,
        r.faultDescription,
        repairDeviceName(r),
        r.handlerName,
      ),
  ),
);
const detail = ref<RepairCase>(),
  sheet = ref<RepairCase>(),
  draft = ref<ReturnType<typeof repairForm>>(),
  target = ref<RepairCase>();
const assigned = ref<{ id: number; name: string; studentNo: string }>();
const handler = ref(0),
  frame = ref<HTMLIFrameElement>(),
  ready = ref(false),
  enlarged = ref(false);
function toggleZoom() {
  const root = frame.value?.contentDocument?.documentElement;
  if (!root) return;
  const position = root.scrollTop / root.scrollHeight;
  enlarged.value = root.classList.toggle("enlarged");
  root.scrollTop = position * root.scrollHeight;
}
const base = ref(""),
  error = ref(""),
  action = ref(""),
  code = ref("");
const hints = computed(() => {
  const d = draft.value;
  return d ? riskHints(d.intake, d.faultDescription, d.deviceModel) : [];
});
function snapshot() {
  return JSON.stringify([draft.value, handler.value]);
}
function edit(r?: RepairCase) {
  detail.value = undefined;
  draft.value = repairForm(r);
  requestId = crypto.randomUUID();
  handler.value = r?.handlerUserId ?? w.who().id;
  assigned.value =
    w.data.members.find((m) => m.id === handler.value) ??
    (r?.handlerUserId ? { id: r.handlerUserId, name: r.handlerName ?? "", studentNo: "" } : undefined);
  base.value = snapshot();
  error.value = "";
}
function ask(r: RepairCase, op: string) {
  target.value = r;
  action.value = op;
  password.value = code.value = error.value = "";
}
async function save() {
  if (busy.value) return;
  busy.value = true;
  try {
    const list = w.data.repairs;
    if (!api) w.write();
    requireThat(w.role() !== "MEMBER", "无权处理维修。");
    const d = draft.value!,
      m =
        api && assigned.value?.id === handler.value
          ? assigned.value
          : w.data.members.find((m) => m.id === handler.value && m.status === "ACTIVE");
    const issue = Object.values(validateRepairForm(d, m ?? null).errors)[0];
    requireThat(!issue && m, issue || "请选择负责人。");
    const prev = list.find((r) => r.id === d.id);
    requireThat(!d.id || (prev && !prev.deletedAt), "记录已移除。");
    if (prev && action.value !== "保存修改") return ask(prev, "保存修改");
    if (api) {
      requireThat(!prev || prev.webRevision, "请刷新维修记录。");
      const saved = await api.save(
        { ...d, intakeRevision: prev?.intakeRevision ?? "0", handlerName: m.name },
        m.id,
        prev ? { revision: prev.webRevision! } : { requestId },
      );
      tab.value = saved.status;
      page.value = 1;
      draft.value = target.value = undefined;
      action.value = "";
      w.notify(prev ? "维修记录已更新" : "已接修");
      await w.refresh();
      return;
    }
    const id = prev?.id ?? w.data.nextId++;
    const r: RepairCase = {
      ...d,
      id,
      caseNo: prev?.caseNo || "WX-" + id,
      handlerUserId: m.id,
      handlerName: m.name,
      completedAt: d.status === "COMPLETED" ? d.completedAt || stamp().replace(" ", "T") : "",
    };
    requireThat(!r.completedAt || r.completedAt > r.receivedAt, "完成时间必须晚于受理时间。");
    if (prev) Object.assign(prev, r);
    else list.unshift(r);
    tab.value = r.status;
    page.value = 1;
    w.saved("维修事务", prev ? "修改维修" : "接修", r.caseNo);
    draft.value = target.value = undefined;
    action.value = "";
  } catch (e) {
    error.value = message(e);
    action.value = "";
    target.value = undefined;
  } finally {
    busy.value = false;
  }
}
function confirm() {
  if (action.value === "永久删除") {
    if (target.value?.caseNo !== code.value) {
      error.value = "维修编号不匹配。";
      return;
    }
    error.value = "";
    if (api) return apply();
    return w.verify("永久删除维修记录", apply);
  }
  apply();
}
async function apply() {
  if (busy.value) return;
  if (action.value === "保存修改") return save();
  try {
    busy.value = true;
    if (!api) w.write();
    const list = w.data.repairs;
    w.manager();
    const r = target.value!;
    w.admin();
    const index = list.indexOf(r);
    requireThat(action.value === "永久删除" && index >= 0, "工单已不存在。");
    requireThat(r.caseNo === code.value, "维修编号不匹配。");
    if (api && w.server) {
      requireThat(password.value && r.webRevision, "请输入管理员密码并核对记录。");
      await accountApi(w.server).verify(password.value);
      await api.purge({ id: r.id, caseNo: r.caseNo, revision: r.webRevision });
      await w.refresh();
    } else list.splice(index, 1);
    w.saved("维修事务", action.value, r.caseNo);
    target.value = undefined;
    action.value = "";
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
    password.value = "";
  }
}
async function exportRows() {
  if (api) {
    if (busy.value) return;
    busy.value = true;
    try {
      const dates = rows.value.map((r) => r.receivedAt.slice(0, 10)).sort();
      const file = await api.export({
        keyword: search.value,
        status: tab.value,
        from: from.value || dates[0],
        to: to.value || dates.at(-1),
      });
      download("维修事务.xlsx", file);
    } catch (e) {
      w.notify(message(e));
    } finally {
      busy.value = false;
    }
    return;
  }
  w.manager();
  excel("维修事务", [
    ["编号", "设备", "联系人", "联系电话", "故障", "处理", "受理", "完成", "负责人", "状态", "备注"],
    ...rows.value.map((r) => [
      r.caseNo,
      repairDeviceName(r),
      r.ownerName,
      r.ownerPhone,
      r.faultDescription,
      r.serviceDescription,
      repairDateTime(r.receivedAt),
      repairDateTime(r.completedAt),
      r.handlerName,
      repairStates[r.status],
      r.remark,
    ]),
  ]);
  w.saved("维修事务", "导出维修", rows.value.length + " 条");
}
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar">
        <h2>
          <Wrench />
          维修工单
        </h2>
        <div class="actions">
          <button v-if="manage" data-button-kind="entry" :disabled="!rows.length" @click="exportRows">
            <Download />
            导出结果
          </button>
          <PageAction v-if="canEdit">
            <button data-button-kind="action" @click="edit()">
              <Plus />
              接修登记
            </button>
          </PageAction>
        </div>
      </header>
      <div class="segment">
        <button v-for="(title, k) in repairStates" :key="k" :aria-pressed="tab === k" @click="tab = k">
          {{ title }} {{ w.data.repairs.filter((r) => !r.deletedAt && r.status === k).length }}
        </button>
      </div>
      <div class="tools">
        <input v-model="search" type="search" placeholder="编号、联系人、设备或故障" aria-label="查询工单" />
        <RangeFields v-model:from="from" v-model:to="to" />
      </div>
      <div v-if="rows.length" class="orders">
        <article v-for="r in sliced(rows, page, 9)" :key="r.id" class="stack">
          <header class="bar">
            <strong>{{ repairDeviceName(r) }}</strong>
            <span class="badge">{{ r.caseNo }}</span>
          </header>
          <p>{{ r.faultDescription }}</p>
          <div>
            <div>{{ r.ownerName }} · {{ maskRepairPhone(r.ownerPhone) }}</div>
            <small>{{ repairDateTime(r.receivedAt) }}　{{ r.handlerName }} 负责</small>
          </div>
          <div class="actions">
            <IconAction label="详情" @click="detail = r" />
            <IconAction v-if="canEdit" label="编辑" @click="edit(r)" />
            <button
              class="icon-btn"
              :title="repairAgreementLabel(r.agreementType)"
              :aria-label="repairAgreementLabel(r.agreementType)"
              @click="
                ready = false;
                sheet = r;
              "
            >
              <FileText />
            </button>
            <IconAction v-if="admin" class="danger" label="永久删除" @click="ask(r, '永久删除')" />
          </div>
        </article>
      </div>
      <p v-else class="blank">暂无符合条件的工单</p>
      <Pager v-model="page" :total="rows.length" :size="9" />
    </section>
    <Layer
      v-if="draft"
      :title="draft.id ? '编辑工单' : '接修登记'"
      drawer
      :dirty="base !== snapshot()"
      @close="draft = undefined"
      v-slot="{ cancel }"
    >
      <form class="repair-form" @submit.prevent="save">
        <h3>基本信息</h3>
        <div class="fields">
          <label>
            联系人
            <input v-model.trim="draft.ownerName" required maxlength="64" />
          </label>
          <label>
            联系电话
            <input v-model.trim="draft.ownerPhone" type="tel" maxlength="40" />
          </label>
          <label>
            协议类型
            <select v-model="draft.agreementType">
              <option value="REPAIR">维修协议</option>
              <option value="DISCLAIMER">免责协议</option>
            </select>
          </label>
          <label>
            设备类型
            <input v-model.trim="draft.deviceType" required />
          </label>
          <label>
            品牌
            <input v-model.trim="draft.deviceBrand" />
          </label>
          <label>
            型号
            <input v-model.trim="draft.deviceModel" />
          </label>
          <template v-if="draft.agreementType === 'REPAIR'">
            <label>购买时间<input v-model="draft.intake.purchase" type="month" /></label>
            <label
              >是否在保
              <select v-model="draft.intake.warranty">
                <option value="">留空手填</option>
                <option>是</option>
                <option>否</option>
                <option>不确定</option>
              </select>
            </label>
          </template>
        </div>
        <h3 class="group-title">委托信息</h3>
        <fieldset v-if="draft.agreementType === 'REPAIR'" class="purposes">
          <legend>委托目的（可多选）</legend>
          <div class="choice-grid">
            <label v-for="purpose in purposes" :key="purpose" class="inline">
              <input type="checkbox" v-model="draft.intake.purposes" :value="purpose" />{{ purpose }}
            </label>
          </div>
          <input
            v-if="draft.intake.purposes.includes('其他')"
            v-model.trim="draft.intake.other"
            placeholder="填写其他委托目的"
            aria-label="其他委托目的"
          />
        </fieldset>
        <div class="fields">
          <label class="full">
            携带配件
            <input v-model.trim="draft.accessories" />
          </label>
          <label class="full">
            故障描述
            <textarea v-model.trim="draft.faultDescription" required />
          </label>
        </div>
        <details class="inspection">
          <summary>
            <ClipboardCheck aria-hidden="true" />接机检查 <small>选填</small><ChevronDown aria-hidden="true" />
          </summary>
          <div class="fields">
            <label v-for="(item, key) in inspections" :key="key">
              {{ item.label }}
              <select v-model="draft.intake[key]">
                <option value="">未核验</option>
                <option v-for="choice in item.choices" :key="choice">{{ choice }}</option>
              </select>
            </label>
            <label
              >已知异常
              <input v-model.trim="draft.intake.anomaly" placeholder="其他异常情况" />
            </label>
          </div>
          <div class="choice-grid">
            <label class="inline"><input type="checkbox" v-model="draft.intake.water" />设备进水</label>
            <label class="inline"><input type="checkbox" v-model="draft.intake.special" />特殊结构或原有隐患</label>
          </div>
        </details>
        <aside v-if="hints.length" role="status" class="risk">
          <TriangleAlert aria-hidden="true" />
          <div>
            <strong>接机风险提醒</strong>
            <p v-for="hint in hints" :key="hint">{{ hint }}</p>
          </div>
        </aside>
        <div class="tools">
          <label class="inline">
            <input type="checkbox" v-model="draft.dataBackupConfirmed" />
            数据已备份
          </label>
          <label class="inline">
            <input type="checkbox" v-model="draft.riskAcknowledged" />
            风险已告知
          </label>
          <label class="inline">
            <input type="checkbox" v-model="draft.privacyAcknowledged" />
            隐私已告知
          </label>
        </div>
        <h3 class="group-title">维修信息</h3>
        <strong>负责人</strong>
        <MemberLookup v-model="handler" :find="api?.handlers" :initial="assigned" @picked="assigned = $event" />
        <label>
          受理时间
          <input type="datetime-local" v-model="draft.receivedAt" required />
        </label>
        <label>
          状态
          <select v-model="draft.status">
            <option v-for="(s, k) in repairStates" :key="k" :value="k">{{ s }}</option>
          </select>
        </label>
        <label v-if="draft.status === 'COMPLETED'">
          完成时间
          <input type="datetime-local" v-model="draft.completedAt" required />
        </label>
        <label>
          处理内容
          <textarea v-model.trim="draft.serviceDescription" />
        </label>
        <label>
          备注
          <input v-model.trim="draft.remark" />
        </label>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="cancel">取消</button>
          <button data-button-kind="action">保存</button>
        </footer>
      </form>
    </Layer>
    <Layer
      drawer
      v-if="detail"
      :title="detail.caseNo + ' · ' + repairStates[detail.status]"
      @close="detail = undefined"
    >
      <RecordStepper :rows="sliced(rows, page, 9)" :current="detail" @choose="detail = $event" />
      <h3>{{ repairDeviceName(detail) }}</h3>
      <p>
        {{ detail.ownerName }}　{{ detail.ownerPhone || "未留电话" }}
        <br />
        随附物品　{{ detail.accessories || "无" }}
      </p>
      <div v-if="detail.intake" class="intake-detail">
        <p v-if="detail.intake.purchase">购买时间　{{ detail.intake.purchase }}</p>
        <p v-if="detail.intake.warranty">是否在保　{{ detail.intake.warranty }}</p>
        <p v-if="commission(detail.intake)">委托目的　{{ commission(detail.intake) }}</p>
        <template v-for="(item, key) in inspections" :key="key">
          <p v-if="detail.intake[key]">{{ item.label }}　{{ detail.intake[key] }}</p>
        </template>
        <p v-if="anomalies(detail.intake)">已知异常　{{ anomalies(detail.intake) }}</p>
        <p v-if="detail.intake.special">特殊结构或原有隐患</p>
      </div>
      <p>
        故障　{{ detail.faultDescription }}
        <br />
        处理　{{ detail.serviceDescription || "暂无" }}
        <br />
        备注　{{ detail.remark || "无" }}
      </p>
      <p>
        备份{{ detail.dataBackupConfirmed ? "已确认" : "未确认" }} · 风险{{
          detail.riskAcknowledged ? "已告知" : "未确认"
        }}
        · 隐私{{ detail.privacyAcknowledged ? "已告知" : "未确认" }}
      </p>
      <p>
        {{ detail.handlerName }} 受理于 {{ repairDateTime(detail.receivedAt) }}
        <br />
        完成于 {{ repairDateTime(detail.completedAt) }}
      </p>
      <footer v-if="canEdit && !detail.deletedAt">
        <button data-button-kind="action" @click="edit(detail)">编辑</button>
      </footer>
    </Layer>
    <Layer v-if="sheet" wide :title="repairAgreementLabel(sheet.agreementType)" @close="sheet = undefined">
      <iframe
        ref="frame"
        title="协议预览"
        sandbox="allow-same-origin allow-modals"
        :srcdoc="agreement(sheet)"
        @load="
          ready = true;
          enlarged = false;
        "
      />
      <footer>
        <button
          v-if="repairAgreementFormType(sheet.agreementType) === 'REPAIR'"
          data-button-kind="entry"
          :disabled="!ready"
          @click="toggleZoom"
        >
          <ZoomOut v-if="enlarged" /><ZoomIn v-else />{{ enlarged ? "适合宽度" : "放大查看" }}
        </button>
        <button data-button-kind="action" :disabled="!ready" @click="frame?.contentWindow?.print()">
          <Printer />
          打印协议
        </button>
      </footer>
    </Layer>
    <Confirm
      v-if="target"
      :title="action + '？'"
      :danger="action === '永久删除'"
      :error="error"
      @close="
        target = undefined;
        action = '';
      "
      @confirm="confirm"
    >
      <p>{{ target.caseNo }} · {{ repairDeviceName(target) }}</p>
      <label v-if="action === '永久删除'">
        工单将永久删除，输入维修编号确认
        <input v-model.trim="code" />
      </label>
      <label v-if="api && action === '永久删除'"
        >管理员密码<input v-model="password" type="password" autocomplete="current-password"
      /></label>
    </Confirm>
  </div>
</template>
<style scoped>
.repair-form .group-title,
.inspection {
  border-top: 1px solid var(--soft-line);
  padding-top: 18px;
}
.repair-form .group-title {
  margin-top: 6px;
}
.repair-form .purposes {
  min-width: 0;
  padding: 0;
  border: none;
}
.purposes legend {
  padding: 0;
  margin-bottom: 6px;
}
.choice-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(190px, 100%), 1fr));
  gap: 2px 12px;
}
.choice-grid .inline {
  min-height: 40px;
  cursor: pointer;
  flex-wrap: nowrap;
}
.repair-form textarea {
  min-height: 68px;
}
.inspection {
  padding: 6px 0;
  border-bottom: 1px solid var(--soft-line);
}
.inspection summary {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 46px;
  font-size: 16px;
  font-weight: 600;
  list-style: none;
  cursor: pointer;
}
.inspection summary::-webkit-details-marker {
  display: none;
}
.inspection summary svg {
  color: var(--theme-accent);
}
.inspection summary svg:last-child {
  margin-left: auto;
  transition: transform 180ms var(--web-ease);
}
.inspection[open] summary svg:last-child {
  transform: rotate(180deg);
}
.inspection summary small {
  font-weight: 400;
}
.inspection .fields {
  padding-block: 10px;
}
.risk {
  display: flex;
  gap: 10px;
  padding: 12px;
  color: #834508;
  background: #fff5e2;
  border-radius: var(--web-inner);
}
.risk p {
  margin-top: 3px;
  color: inherit;
}
.intake-detail:empty {
  display: none;
}
.repair-form footer {
  position: sticky;
  bottom: calc(-1 * var(--pad));
  z-index: 1;
  padding: 14px var(--pad);
  margin: 0 calc(-1 * var(--pad)) calc(-1 * var(--pad));
  background: white;
  border-top: 1px solid var(--soft-line);
}
.repair-form footer button {
  min-width: 86px;
}
.repair-form :is(input, select, textarea) {
  scroll-margin-bottom: 72px;
}
@media (min-width: 390px) and (max-width: 680px) {
  .repair-form .fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }
}

.orders {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  container: orders / inline-size;
  gap: 10px;
}
.orders article {
  padding: 16px;
  border: 1px solid var(--soft-line);
  border-radius: var(--web-inner);
  background: linear-gradient(150deg, var(--theme-workspace), white);
  overflow-wrap: anywhere;
}
.orders article > p {
  min-height: 46px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
@container orders (min-width: 820px) {
  .orders article {
    grid-template-columns: minmax(0, 1fr) minmax(200px, auto) auto;
    align-items: center;
    gap: 4px 24px;
    background: white;
    padding: 16px 12px;
    border: 0;
    border-radius: 0;
    border-top: 1px solid var(--soft-line);
  }
  .orders article:hover {
    background: var(--web-group);
  }
  .orders article header {
    justify-content: flex-start;
  }
  .orders article > p {
    grid-column: 1;
    min-height: 0;
  }
  .orders article > div {
    grid-row: 1 / 3;
    grid-column: 2;
  }
  .orders article > .actions {
    grid-column: 3;
  }
}
iframe {
  width: 100%;
  height: 58dvh;
  border: 1px solid var(--soft-line);
  border-radius: var(--web-inner);
  background: white;
}
</style>
