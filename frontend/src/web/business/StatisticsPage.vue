<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import HourMix from "../ui/HourMix.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, ref } from "vue";
import { ChartColumn, Download } from "@lucide/vue";
import { roleLabel } from "../../app/adminNavigation";
import { useWorkspace } from "../preview/workspace";
import { summary, calendar, type Statistic } from "./statistics";
import { dayKey, contains, roundHours, sliced, usePage } from "../ui/work";
import { reportsApi } from "../api/reports";
import { message } from "../ui/work";
import { excel, download as saveFile } from "../ui/sheet";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import Pager from "../ui/Pager.vue";
import RangeFields from "../ui/RangeFields.vue";
import type { PreviewKiosks } from "../preview/kiosksPreview";
const { source } = defineProps<{ source: PreviewKiosks }>();
const w = useWorkspace();
const from = ref(dayKey(-6)),
  to = ref(dayKey()),
  search = ref(""),
  grade = ref(""),
  role = ref("");
const tabs = { totalHours: "合计排行", attendanceHours: "值班排行", trainingHours: "培训排行", days: "每日明细" };
const tab = ref<keyof typeof tabs>("totalHours");
const page = usePage(from, to, search, grade, role, tab);
const detail = ref<Statistic>();
const stats = computed(() => summary(w, from.value, to.value));
const filtered = computed(() =>
  stats.value.filter(
    (s) =>
      contains(search.value, s.name, s.studentNo) &&
      (!grade.value || s.grade === grade.value) &&
      (!role.value || s.role === role.value),
  ),
);
const ranked = computed(() => {
  const k = tab.value;
  if (k === "days" || k === "totalHours") return filtered.value;
  return filtered.value
    .filter((s) => (k === "attendanceHours" ? s.attendanceCount : s.trainingCount))
    .sort((a, b) => b[k] - a[k]);
});
const dates = computed(() => {
  const used = new Set(stats.value.flatMap((m) => m.duties.map((r) => r.date)));
  const sorted = [...used].sort();
  const a = from.value || sorted[0] || dayKey(),
    b = to.value || sorted.at(-1) || dayKey();
  return calendar(a, b).filter((d) => used.has(d) || source.state.weekdays.includes(new Date(d).getUTCDay() || 7));
});
function sum(k: "totalHours" | "trainingHours" | "attendanceHours") {
  return roundHours(filtered.value.reduce((n, r) => n + r[k], 0));
}
function hours(s: Statistic, d: string) {
  const records = s.duties.filter((r) => r.date === d);
  return records.length ? records.reduce((n, r) => n + r.hours, 0) : "—";
}
const exporting = ref(false);
async function download() {
  if (exporting.value) return;
  if (w.server) {
    const start = from.value,
      end = to.value;
    if (!start || !end || start > end) return w.notify("请选择有效的起止日期。");
    exporting.value = true;
    try {
      const file = await reportsApi(w.server).standard({ from: start, to: end });
      saveFile("标准统计_" + start + "_" + end + ".xlsx", file);
    } catch (e) {
      w.notify(message(e));
    } finally {
      exporting.value = false;
    }
    return;
  }
  excel("标准统计_" + (from.value || "全部") + "_" + (to.value || "至今"), [
    ["学号", "姓名", "年级", "角色", "值班次数", "值班时长", "培训次数", "培训时长", "合计时长"],
    ...stats.value.map((r) => [
      r.studentNo,
      r.name,
      r.grade,
      roleLabel(r.role),
      r.attendanceCount,
      r.attendanceHours,
      r.trainingCount,
      r.trainingHours,
      r.totalHours,
    ]),
  ]);
  w.saved("数据统计", "导出标准统计", stats.value.length + " 人");
}
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar">
        <h2>
          <ChartColumn />
          时长汇总
        </h2>
        <PageAction>
          <button
            data-button-kind="action"
            :disabled="!stats.length || exporting"
            title="导出所选时段的全部标准统计，包含未显示的筛选结果"
            @click="download"
          >
            <Download />
            导出本期标准统计
          </button>
        </PageAction>
      </header>
      <div class="tools">
        <RangeFields v-model:from="from" v-model:to="to" />
        <input type="search" v-model="search" aria-label="姓名或学号" placeholder="搜索姓名或学号" />
        <select v-model="role" aria-label="角色">
          <option value="">全部角色</option>
          <option v-for="k in ['MEMBER', 'MINISTER', 'PRESIDENT', 'ADMIN'] as const" :key="k" :value="k">
            {{ roleLabel(k) }}
          </option>
        </select>
        <select v-model="grade" aria-label="年级">
          <option value="">全部年级</option>
          <option v-for="g in new Set(stats.map((r) => r.grade).filter(Boolean))" :key="g">{{ g }}</option>
        </select>
      </div>
      <div class="metrics">
        <div class="metric-item">
          合计小时
          <strong>{{ sum("totalHours") }}</strong>
        </div>
        <div class="metric-item">
          参与人数
          <strong>{{ filtered.length }}</strong>
        </div>
        <div class="metric-item">
          值班小时
          <strong>{{ sum("attendanceHours") }}</strong>
        </div>
        <div class="metric-item">
          培训小时
          <strong>{{ sum("trainingHours") }}</strong>
        </div>
      </div>
      <HourMix :duty="sum('attendanceHours')" :training="sum('trainingHours')" />
    </section>
    <section class="web-card stack">
      <div class="segment">
        <button v-for="(label, k) in tabs" :key="k" :aria-pressed="tab === k" @click="tab = k">{{ label }}</button>
      </div>
      <p v-if="tab === 'days' && dates.length > 366" class="note">日期跨度较大，请缩小范围后查看每日明细。</p>
      <div v-else-if="ranked.length" class="grid-scroll" :class="{ 'record-list': tab !== 'days' }">
        <table>
          <thead>
            <tr>
              <th>排名</th>
              <th>成员</th>
              <template v-if="tab === 'days'">
                <th v-for="d in dates" :key="d">{{ d.slice(5) }}</th>
              </template>
              <template v-else>
                <th>年级</th>
                <th>值班</th>
                <th>培训</th>
              </template>
              <th>合计</th>
              <th>来源</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(s, i) in sliced(ranked, page)" :key="s.id">
              <td class="rank-cell">
                <span class="badge" :class="{ good: page === 1 && i < 3 }">{{ (page - 1) * 10 + i + 1 }}</span>
              </td>
              <td class="primary-cell">
                {{ s.name }}
                <small>{{ s.studentNo }}</small>
              </td>
              <template v-if="tab === 'days'">
                <td v-for="d in dates" :key="d">{{ hours(s, d) }}</td>
              </template>
              <template v-else>
                <td>{{ s.grade || "—" }}</td>
                <td data-field="值班">
                  {{ s.attendanceHours }} 小时
                  <small>{{ s.attendanceCount }} 次</small>
                </td>
                <td data-field="培训">
                  {{ s.trainingHours }} 小时
                  <small>{{ s.trainingCount }} 次</small>
                </td>
              </template>
              <td data-field="合计">
                <strong>{{ s.totalHours }} 小时</strong>
                <div class="track">
                  <i :style="{ width: (100 * s.totalHours) / Math.max(1, filtered[0]?.totalHours || 0) + '%' }" />
                </div>
              </td>
              <td class="row-action"><IconAction label="明细" @click="detail = s" /></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="blank">所选范围内暂无有效记录</p>
      <Pager v-model="page" :total="ranked.length" :size="10" />
    </section>
    <Layer v-if="detail" drawer :title="detail.name + ' · ' + detail.totalHours + ' 小时'" @close="detail = undefined">
      <RecordStepper :rows="sliced(ranked, page)" :current="detail" @choose="detail = $event" />
      <h3>有效值班 · {{ detail.attendanceCount }} 次</h3>
      <div v-for="(d, i) in detail.duties" :key="i" class="bar">
        <span>{{ d.date }}　{{ d.start }} – {{ d.end }}</span>
        <strong>{{ d.hours }} 小时</strong>
      </div>
      <h3>培训 · {{ detail.trainingCount }} 次</h3>
      <div v-for="r in detail.training" :key="r.id" class="bar">
        <span>{{ r.date }}　{{ r.title }}</span>
        <strong>{{ r.hours }} 小时</strong>
      </div>
      <p class="note">值班按每条有效记录独立四舍五入。培训按登记时长累计，零时长不计次数。</p>
    </Layer>
  </div>
</template>
<style scoped>
.track {
  height: 5px;
  background: var(--soft-line);
  border-radius: 5px;
  margin-top: 5px;
  width: 84px;
}
.track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--theme-accent);
}
</style>
