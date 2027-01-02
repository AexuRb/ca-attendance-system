<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, ref } from "vue";
import { History } from "@lucide/vue";
import { useWorkspace, type Entry } from "../preview/workspace";
import { usePage, sliced, contains, between } from "../ui/work";
import AuditRecords from "./AuditRecords.vue";
import { excel } from "../ui/sheet";
import RangeFields from "../ui/RangeFields.vue";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import { actionName, areaName } from "../api/audit";
import RetentionControl from "./RetentionControl.vue";
import Pager from "../ui/Pager.vue";
const w = useWorkspace(),
  search = ref(""),
  action = ref(""),
  from = ref(""),
  to = ref("");
const security = w.data.openSecurityEvents;
w.data.openSecurityEvents = false;
const tab = ref(security ? 2 : 0),
  tabs = ["全部日志", "登录日志", "安全事件", "业务操作"];
const actionLabel = (action: string) => (w.readOnly ? actionName(action) : action);
const areaLabel = (area: string) => (w.readOnly ? areaName(area) : area);
const page = usePage(search, action, from, to, tab);
const detail = ref<Entry>();
function category(r: Entry) {
  if (/LOGIN|LOGOUT|登录|退出/.test(r.action)) return 1;
  if (/PASSWORD|FAILURE|LOCK|SESSION|SECURITY|BACKUP|USER_STATUS/.test(r.action) ||
      ["会话管理", "账号安全", "设备管理", "系统维护", "成员名册"].includes(r.area)) return 2;
  return 3;
}
const rows = computed(() =>
  w.data.logs.filter(
    (r) =>
      (!tab.value || tab.value === category(r)) &&
      (!action.value || r.action === action.value) &&
      between(r.time.slice(0, 10), from.value, to.value) &&
      contains(search.value, areaLabel(r.area), actionLabel(r.action), r.actor, r.detail, r.account),
  ),
);
function exportRows() {
  w.admin();
  w.verify("导出操作日志", () => {
    excel("操作日志", [
      ["时间", "操作人", "账号", "模块", "操作", "对象", "详情", "修改前", "修改后"],
      ...rows.value.map((r) => [r.time, r.actor, r.account, r.area, r.action, r.id, r.detail, r.before, r.after]),
    ]);
    w.saved("操作日志", "导出日志", rows.value.length + " 条");
  });
}
</script>
<template>
  <div class="work">
    <AuditRecords v-if="w.server" :client="w.server" :security="security" />
    <section v-else class="web-card stack">
      <header class="bar">
        <h2>
          <History />
          审计记录
          <small>{{ rows.length }} 条</small>
        </h2>
        <div class="actions">
          <RetentionControl v-if="!w.readOnly" logs />
          <PageAction>
            <button
              v-if="!w.readOnly"
              data-button-kind="action"
              :disabled="!rows.length"
              @click="exportRows"
            >
              导出日志
            </button>
          </PageAction>
        </div>
      </header>
      <div class="segment">
        <button
          v-for="(t, i) in tabs"
          :key="t"
          :aria-pressed="tab === i"
          @click="
            tab = i;
            action = '';
          "
        >
          {{ t }}
        </button>
      </div>
      <div class="tools">
        <input v-model="search" type="search" placeholder="操作人、模块或详情" aria-label="搜索日志" />
        <select v-model="action" aria-label="操作类型">
          <option value="">全部操作</option>
          <option v-for="op in new Set(w.data.logs.map((r) => r.action))" :key="op" :value="op">{{ actionLabel(op) }}</option>
        </select>
        <RangeFields v-model:from="from" v-model:to="to" />
      </div>
      <div v-if="rows.length" class="grid-scroll record-list">
        <table>
          <thead>
            <tr>
              <th>操作时间</th>
              <th>操作人</th>
              <th>模块</th>
              <th>操作</th>
              <th>详情</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in sliced(rows, page)" :key="r.id">
              <td class="primary-cell">{{ r.time }}</td>
              <td data-field="操作人">{{ r.actor }}</td>
              <td data-field="模块">{{ areaLabel(r.area) }}</td>
              <td data-field="操作">{{ actionLabel(r.action) }}</td>
              <td class="row-action"><IconAction label="查看" @click="detail = r" /></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="blank" v-else>暂无符合条件的记录。</p>
      <Pager v-model="page" :total="rows.length" :size="10" />
    </section>
    <Layer drawer v-if="detail" title="操作详情" @close="detail = undefined">
      <RecordStepper :rows="sliced(rows, page)" :current="detail" @choose="detail = $event" />
      <h3>{{ areaLabel(detail.area) }} · {{ actionLabel(detail.action) }}</h3>
      <p>{{ detail.time }}　{{ detail.actor }} {{ detail.account }}</p>
      <p>{{ detail.detail }}</p>
      <p v-if="detail.before">修改前　{{ detail.before }}</p>
      <p v-if="detail.after">修改后　{{ detail.after }}</p>
    </Layer>
  </div>
</template>
