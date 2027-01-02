<script setup lang="ts">
import HourMix from "../ui/HourMix.vue";
import { computed, ref, watch } from "vue";
import {
  ArrowUpRight,
  CalendarDays,
  CheckCheck,
  ChevronRight,
  Clock3,
  LayoutGrid,
  ChartNoAxesColumn,
  Megaphone,
  Calendar,
  UsersRound,
  UserRound,
  ClipboardCheck,
  BadgeCheck,
} from "@lucide/vue";
import { roleLabel } from "../../app/adminNavigation";
import { memberAssessments } from "../../features/members/memberDirectory";
import { useWorkspace } from "../preview/workspace";
import { dayKey, stamp, roundHours } from "../ui/work";
import { onSite, skillEligible } from "./records";
import { pending } from "./duty";
import { weekdays } from "./shifts";
import { buildWeek, type DutyRules } from "./weekAgenda";
import WeeklyAgenda from "./WeeklyAgenda.vue";
import { bulletins, type Notice } from "./affairs";
import { summary } from "./statistics";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import RangeFields from "../ui/RangeFields.vue";

const { mine = false, rules } = defineProps<{ mine?: boolean; rules: DutyRules }>();
const w = useWorkspace(),
  d = w.data,
  me = w.who(),
  go = w.navigate;
const today = computed(() => dayKey(0, d.now)),
  weekday = computed(() => new Date(today.value).getUTCDay() || 7);
const leader = w.role() === "ADMIN" || w.role() === "PRESIDENT";
const notices = computed(() => bulletins(d.notices, d.now).slice(0, 3)),
  notice = ref<Notice>();
const from = ref(today.value.slice(0, 4) + "-01-01"),
  to = ref(today.value);
const personal = computed(() => summary(w, from.value, to.value, me.id)[0]);
const records = computed(() => d.duties.filter((r) => r.dutyDate === today.value));
const present = computed(() =>
  records.value.filter(onSite).map((r) => ({ r, m: d.members.find((m) => m.id === r.userId) })),
);
const hours = computed(() => roundHours(summary(w, today.value, today.value).reduce((s, r) => s + r.totalHours, 0)));
const count = computed(() => d.duties.filter((r) => pending(w, r)).length);
const repairs = computed(() => d.repairs.filter((r) => r.status === "REPAIRING" && !r.deletedAt).length);
const week = computed(() => buildWeek(today.value, rules, leader ? d.sessions : []));
const trainingCount = computed(() => week.value.reduce((sum, day) => sum + day.trainingCount, 0));
function openTraining(id: number) {
  d.selectedCourse = id;
  go("TRAINING");
}
const links = computed<{ label: string; key: import("../navigation").Destination; icon: typeof Clock3 }[]>(() => [
  { label: "值班记录", key: "ATTENDANCE", icon: Clock3 },
  { label: "排班管理", key: "SCHEDULES", icon: CalendarDays },
  w.readOnly
    ? leader ? { label: "数据中心", key: "DATA", icon: ClipboardCheck } : { label: "维修事务", key: "REPAIRS", icon: ClipboardCheck }
    : leader
    ? { label: "签到台管理", key: "KIOSKS", icon: ClipboardCheck }
    : { label: "技能考核", key: "SKILLS", icon: CheckCheck },
  { label: "数据统计", key: "STATISTICS", icon: ChartNoAxesColumn },
]);
const stats = computed(() => [
  { label: "今日签到", value: records.value.length, unit: "次", key: "ATTENDANCE" as const },
  { label: "今日时长", value: hours.value, unit: "小时", key: "STATISTICS" as const },
  { label: "待审核", value: count.value, unit: "条", key: "REVIEWS" as const },
  { label: "维修中", value: repairs.value, unit: "单", key: "REPAIRS" as const },
  leader
    ? { label: "本周培训", value: trainingCount.value, unit: "场", key: "TRAINING" as const }
    : {
        label: "可考核",
        value: d.members.filter((m) => skillEligible(m, d.duties)).length,
        unit: "人",
        key: "SKILLS" as const,
      },
]);
watch(notices, (list) => {
  if (notice.value) notice.value = list.find((n) => n.id === notice.value?.id);
});
</script>
<template>
  <div class="home-wrap">
    <div class="work home" :class="mine ? 'personal-home' : 'dashboard'">
      <section v-if="mine" class="web-card intro">
        <span class="portrait" aria-hidden="true"><UserRound /></span>
        <small>{{ today.replaceAll("-", " / ") }}　{{ weekdays[weekday - 1] }}</small>
        <h2>{{ me.name }}</h2>
        <p>{{ roleLabel(me.role) }} · {{ me.studentNo }}　{{ me.grade }}</p>
      </section>
      <section v-if="mine" class="web-card stack">
        <header class="bar">
          <h2>
            <Clock3 />
            我的时长
          </h2>
          <div class="tools"><RangeFields v-model:from="from" v-model:to="to" /></div>
        </header>
        <div class="metrics">
          <div class="metric-item">
            合计小时
            <strong>{{ personal?.totalHours ?? 0 }}</strong>
          </div>
          <button class="metric-item" @click="go('MY_DUTY')">
            <ArrowUpRight />
            值班小时
            <strong>{{ personal?.attendanceHours ?? 0 }}</strong>
          </button>
          <button class="metric-item" @click="go('MY_TRAINING')">
            <ArrowUpRight />
            培训小时
            <strong>{{ personal?.trainingHours ?? 0 }}</strong>
          </button>
        </div>
        <HourMix :duty="personal?.attendanceHours ?? 0" :training="personal?.trainingHours ?? 0" />
      </section>
      <div class="stack updates">
        <section v-if="mine" class="web-card stack">
          <h2>
            <BadgeCheck />
            技能考核
          </h2>
          <div v-for="a in memberAssessments" :key="a.key" class="bar">
            {{ a.label }}
            <span class="badge" :class="me[a.key] === 'PASSED' ? 'good' : 'warn'">
              {{ me[a.key] === "PASSED" ? "通过" : "未通过" }}
            </span>
          </div>
        </section>
        <section class="web-card stack announcements">
          <div v-if="!mine" class="bar greeting">
            <h2>你好，{{ me.name }}</h2>
            <time :datetime="today">
              <Calendar />
              {{ today.replaceAll("-", " / ") }}　{{ weekdays[weekday - 1] }}
            </time>
          </div>
          <header class="bar">
            <h2>
              <Megaphone />
              协会公告
            </h2>
            <button v-if="!w.readOnly || w.server" class="link" @click="go('NOTICES')">
              全部
              <ChevronRight />
            </button>
          </header>
          <button
            v-for="(n, i) in notices"
            :key="n.id"
            class="news"
            :class="{ featured: i === 0 }"
            @click="notice = n"
          >
            <span class="headline">
              <span class="badge warn" v-if="n.pinned">置顶</span>
              {{ n.title }}
            </span>
            <small>{{ stamp(n.startsAt).slice(5, 10) }}</small>
            <span class="abstract" v-if="i === 0">{{ n.content }}</span>
          </button>
          <p v-if="!notices.length">暂无公告</p>
        </section>
      </div>
      <div v-if="!mine" class="panels">
        <WeeklyAgenda :week="week" :today="today" :now="d.now" @training="openTraining" />
        <section class="web-card stack stats">
          <h2>
            <ChartNoAxesColumn />
            统计信息
          </h2>
          <div>
            <button
              class="stat"
              :class="{ pending: stat.key === 'REVIEWS' && stat.value > 0 }"
              v-for="stat in stats.filter(s => !w.readOnly || s.key !== 'SKILLS')"
              :key="stat.key"
              @click="go(stat.key)"
            >
              <span>{{ stat.label }}</span>
              <strong>
                {{ stat.value }}
                <small>{{ stat.unit }}</small>
              </strong>
            </button>
          </div>
        </section>
        <section class="web-card stack shortcuts">
          <h2>
            <LayoutGrid />
            常用入口
          </h2>
          <div class="tools">
            <button v-for="link in links" :key="link.key" data-button-kind="entry" @click="go(link.key)">
              <component :is="link.icon" />
              {{ link.label }}
              <ChevronRight class="forward" />
            </button>
          </div>
        </section>
      </div>
      <section v-if="!mine" class="web-card stack presence">
        <header class="bar">
          <h2>
            <UsersRound />
            当前在场
            <span class="badge">{{ present.length }} 人</span>
          </h2>
          <button v-if="!w.readOnly || leader" class="link" @click="go(leader ? 'MEMBERS' : 'SKILLS')">
            {{ leader ? "成员名册" : "登记考核" }}
            <ChevronRight />
          </button>
        </header>
        <div v-if="present.length" class="grid-scroll">
          <table>
            <thead>
              <tr>
                <th>姓名</th>
                <th>签到</th>
                <th v-for="a in memberAssessments" :key="a.key">{{ a.shortLabel }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="{ r, m } in present" :key="r.id">
                <td>{{ m?.name ?? r.name }}</td>
                <td>{{ r.checkInTime }}</td>
                <td v-for="a in memberAssessments" :key="a.key">
                  <span v-if="m?.[a.key]" class="badge" :class="m[a.key] === 'PASSED' ? 'good' : 'off'">
                    {{ m[a.key] === "PASSED" ? "通过" : "未通过" }}
                  </span>
                  <span v-else>—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="blank">当前暂无在场人员</p>
      </section>
      <Layer drawer
        v-if="notice && notices.some((n) => n.id === notice?.id)"
        :title="notice.title"
        @close="notice = undefined"
      >
        <RecordStepper :rows="notices" :current="notice" @choose="notice = $event" />
        <small>{{ stamp(notice.startsAt) }}</small>
        <p style="white-space: pre-wrap">{{ notice.content }}</p>
      </Layer>
    </div>
  </div>
</template>
<style scoped>
.home-wrap {
  container: home / inline-size;
}

.intro h2,
.greeting h2 {
  font-size: clamp(23px, 2vw, 30px);
}
.intro {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  column-gap: clamp(12px, 2vw, 24px);
}
.portrait {
  grid-row: span 3;
  display: grid;
  place-items: center;
  width: clamp(50px, 7vw, 76px);
  aspect-ratio: 1;
  border-radius: 50%;
  background: var(--web-selected);
  color: white;
  box-shadow:
    var(--web-selected-shadow),
    0 0 0 3px #fffb;
}
.portrait svg {
  width: 55%;
  height: 55%;
  stroke-width: 1.6;
}
.intro h2 {
  margin: 6px 0;
}
.intro p,
.intro small {
  color: var(--theme-ink);
}
.home .metrics .metric-item {
  display: block;
  text-align: left;
  padding: 20px;
  border-radius: var(--web-inner);
}
.home button.metric-item:hover {
  box-shadow: inset 0 0 0 2px var(--theme-accent);
}
.home .metric-item small {
  font-weight: 400;
}

.personal-home {
  grid-template-columns: minmax(0, 1.6fr) minmax(280px, 1fr);
  align-items: start;
}
@container home (min-width: 840px) {
  .personal-home .updates {
    grid-column: 2;
    grid-row: 1 / 3;
  }
  .personal-home .announcements { order: -1; }
}
@container home (width < 840px) {
  .personal-home { grid-template-columns: minmax(0, 1fr); }
}
.dashboard {
  --pad: clamp(16px, 1.45vw, 24px);
  --space: clamp(12px, 1.15vw, 18px);
  gap: var(--space);
  grid-template-columns: minmax(0, 1fr) clamp(300px, 30%, 400px);
}
.dashboard .greeting {
  margin: calc(-1 * var(--pad)) calc(-1 * var(--pad)) 6px;
  padding: 18px var(--pad);
  border-radius: var(--web-card) var(--web-card) 0 0;
  border-bottom: 1px solid var(--web-hairline);
  background: linear-gradient(114deg, var(--theme-tint), var(--web-group) 75%, white);
}
.home .web-card.intro {
  background:
    radial-gradient(ellipse at 95% 10%, #fff9, transparent 69%),
    linear-gradient(110deg, var(--theme-glow), var(--theme-tint));
  box-shadow:
    inset 0 0 0 1px rgb(255 255 255 / 60%),
    var(--shadow);
}
.greeting time {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--theme-muted);
}
.greeting time svg {
  color: var(--theme-accent);
  width: 16px;
}
.dashboard .presence {
  grid-column: 2;
  grid-row: 1/3;
  grid-template-rows: auto minmax(0, 1fr);
}
.presence .grid-scroll {
  max-height: max(390px, 62dvh);
}
@container home (min-width: 701px) and (max-width: 929px) {
  .dashboard .presence {
    align-self: start;
    position: sticky;
    top: 84px;
  }
  .presence .grid-scroll { max-height: max(220px, 100dvh - 200px); }
}
.presence th {
  position: sticky;
  top: 0;
}
.presence :is(th, td) {
  padding: 12px 5px;
  text-align: center;
}
.presence td:first-child {
  white-space: normal;
  font-weight: 500;
  overflow-wrap: anywhere;
}
.presence td:nth-child(2) {
  color: var(--theme-muted);
}
.presence tbody tr:last-child td {
  border-bottom: 0;
}
.presence .badge {
  padding: 4px 7px;
  font-weight: 500;
}
.dashboard .web-card h2 > svg,
.personal-home .web-card h2 > svg {
  width: 26px;
  height: 26px;
  padding: 4px;
  background: var(--theme-tint);
  border-radius: 8px;
  stroke-width: 2;
}
.dashboard :is(.panels, .presence) h2 {
  font-size: 17px;
  gap: 7px;
}
.home .updates,
.home .panels {
  min-width: 0;
}
.dashboard .panels {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(166px, 1.04fr) minmax(146px, 0.94fr);
  gap: var(--space);
}
.dashboard .announcements {
  gap: 10px;
}
.home .news.featured {
  background: var(--web-group);
  padding: 11px 14px;
  row-gap: 4px;
  border-radius: var(--web-inner);
}
.dashboard .news:not(.featured) {
  padding-inline: 14px;
}
.dashboard .news.featured + .news {
  border: none;
  padding-block: 0;
}
.home .news.featured:is(:hover, :focus-visible) {
  background: var(--theme-tint);
}
.home .news {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  text-align: left;
  gap: 8px 12px;
  background: transparent;
  padding: 4px 0;
  overflow-wrap: anywhere;
}
.headline .badge {
  margin-right: 8px;
  vertical-align: middle;
}
.news.featured .headline {
  font-size: 17px;
  font-weight: var(--theme-title-weight, 600);
}
.news .abstract {
  grid-column: 1/-1;
  color: var(--theme-muted);
  line-height: 1.7;
  text-wrap: pretty;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.home .news + .news {
  border-top: 1px solid var(--soft-line);
  padding-top: 9px;
  border-radius: 0;
}
.home button:hover {
  color: var(--theme-accent);
}
.shortcuts .tools button {
  flex: auto;
}
.dashboard :is(.shortcuts, .stats) {
  grid-template-rows: auto 1fr;
}
.dashboard .stats > div {
  display: grid;
  grid-auto-rows: 1fr;
}
.dashboard .shortcuts .tools {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  grid-auto-rows: minmax(50px, 1fr);
  gap: 10px;
  align-items: stretch;
  container: entries / inline-size;
}
.dashboard .shortcuts button {
  --ui-button-min-height: 52px;
  --ui-button-fill: var(--web-group);
  --ui-button-border: transparent;
  --ui-button-shadow: none;
  --ui-button-hover-fill: var(--theme-tint);
  --ui-button-hover-border: transparent;
  padding-inline: clamp(8px, 7cqi, 16px);
  justify-content: start;
  gap: 6px;
  font-weight: 500;
}
.dashboard .shortcuts button svg:first-child {
  color: var(--theme-accent);
}
.dashboard .shortcuts .forward {
  width: 15px;
  margin-left: auto;
  color: var(--theme-muted);
}
@container entries (max-width: 127px) {
  .dashboard .shortcuts .forward {
    display: none;
  }
  .dashboard .shortcuts button {
    justify-content: center;
    gap: 6px;
    padding-inline: 2px;
  }
}
.home .stat {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  width: 100%;
  min-height: 49px;
  color: var(--theme-muted);
  border-radius: 0;
}
.home .stat + .stat {
  border-top: 1px solid var(--soft-line);
}
.stat strong {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  margin-left: auto;
  font-size: 22px;
  color: var(--theme-ink);
}
.stat small {
  width: 2em;
  font-size: 12px;
  text-align: left;
  font-weight: 400;
}
.home .stat.pending,
.stat.pending strong,
.stat:is(:hover, :focus-visible) strong {
  color: var(--theme-accent);
}
.home .stat.pending > span {
  font-weight: 600;
}
.home .stat:is(:hover, :focus-visible) {
  background: var(--theme-workspace);
}
@container home (min-width: 930px) and (max-width: 1020px) {
  .dashboard .agenda {
    padding-inline: 14px;
  }
}
@container home (width < 930px) {
  .dashboard .panels {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .dashboard .agenda {
    grid-column: 1/-1;
  }
}
@container (max-width: 700px) {
  .dashboard {
    grid-template-columns: minmax(0, 1fr);
  }
  .dashboard .presence {
    grid-column: auto;
    grid-row: auto;
  }
  .presence .grid-scroll {
    max-height: 360px;
  }
}
@container (max-width: 560px) {
  .intro p {
    font-size: 13px;
  }
  .home .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .home .metrics .metric-item {
    padding: 14px;
  }
  .home .metrics > .metric-item:nth-last-child(3):first-child {
    grid-column: 1/-1;
  }
}
@container home (max-width: 340px) {
  .dashboard .panels {
    grid-template-columns: minmax(0, 1fr);
  }
  .dashboard .shortcuts .tools {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px;
  }
  .dashboard .shortcuts .forward {
    display: none;
  }
  .dashboard .shortcuts button {
    justify-content: center;
    padding-inline: 2px;
    gap: 6px;
  }
}
</style>
