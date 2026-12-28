<script setup lang="ts">
import { dutyApi } from "../api/duty";
import FixedScheduleBoard from "../../pages/admin/schedule/FixedScheduleBoard.vue";
import ScheduleAssigneePicker from "../../features/schedule/ScheduleAssigneePicker.vue";
import type { ScheduleAssigneeOption } from "../../features/schedule/scheduleAssignees";
import type { ScheduleSlot } from "../../features/schedule/scheduleTypes";
import { computed, ref } from "vue";
import { ArrowLeftRight, Clock3, EyeOff, Pencil, Plus, Trash2, UsersRound } from "@lucide/vue";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import { candidate, checkShift, weekdays, slotKey, type Shift } from "./shifts";
import { dayKey, message, requireThat } from "../ui/work";
import Confirm from "../ui/Confirm.vue";
import Layer from "../ui/Layer.vue";
const { source } = defineProps<{ source: PreviewKiosks }>();
const { workspace: w, state } = source;
const { data } = w;
const api = w.server && dutyApi(w.server);
const busy = ref(false);
const can = (!w.readOnly || !!api) && (w.role() === "ADMIN" || w.role() === "PRESIDENT");
// Dates orient the reader within the current week. Edits still apply to recurring weekdays.
const today = computed(() => dayKey(0, data.now));
const week = computed(() => {
  const date = new Date(today.value);
  const current = date.getUTCDay() || 7;
  return weekdays.map((_, i) => dayKey(i + 1 - current, date.getTime()));
});
const selectedDay = ref(state.weekdays[0] ?? 1);
const error = ref(""),
  base = ref("");
const draft = ref<Shift>(),
  removing = ref<Shift>();
const available = computed(() => state.periods.filter((p) => p.enabled));
const days = computed(() =>
  weekdays.map((label, i) => ({
    value: i + 1,
    label,
    short: label.slice(-1),
    enabled: state.weekdays.includes(i + 1),
  })),
);
const staff = computed(() => [...data.members, ...data.recordPeople].filter(candidate));
const byId = computed(() => new Map(staff.value.map((m) => [m.id, m])));
const byNumber = computed(() => new Map(staff.value.map((m) => [m.studentNo, m])));
function option(m: (typeof staff.value)[number]): ScheduleAssigneeOption {
  return { studentNo: m.studentNo, name: m.name, role: m.role === "MEMBER" ? undefined : m.role };
}
const options = computed(() => staff.value.map(option));
const assigned = computed({
  get: () =>
    (draft.value?.people ?? []).flatMap((id) => {
      const person = byId.value.get(id);
      return person ? [option(person)] : [];
    }),
  set: (items: ScheduleAssigneeOption[]) => {
    if (draft.value)
      draft.value.people = items.flatMap((item) => {
        const person = byNumber.value.get(item.studentNo);
        return person ? [person.id] : [];
      });
  },
});
const slots = computed<ScheduleSlot[]>(() =>
  data.shifts
    .filter((s) => can || s.enabled)
    .map((s) => ({
      ...s,
      weekdayName: weekdays[s.weekday - 1]!,
      assignees: s.people.flatMap((id, sortOrder) => {
        const person = byId.value.get(id);
        return person ? [{ id, name: person.name, studentNo: person.studentNo, sortOrder }] : [];
      }),
    })),
);
function selectSlot(slot: ScheduleSlot, archive = false) {
  const shift = data.shifts.find((s) => s.id === slot.id);
  if (!can || !shift) return;
  error.value = "";
  if (archive) removing.value = shift;
  else edit(shift.weekday, shift);
}
function edit(day: number, s?: Shift, period?: string) {
  if (!can) return;
  const first =
    available.value.find((p) => p.startTime.slice(0, 5) + "-" + p.endTime.slice(0, 5) === period) ??
    available.value.find((p) => !data.shifts.some((x) => x.weekday === day && slotKey(x) === slotKey(p))) ??
    available.value[0];
  draft.value = s
    ? { ...s, title: s.title?.trim() ? s.title : "日常值班", people: [...s.people] }
    : {
        id: 0,
        weekday: day,
        startTime: first?.startTime || "",
        endTime: first?.endTime || "",
        enabled: true,
        people: [],
        // Preserve the existing data contract without asking for a title or location.
        title: "日常值班",
        location: "",
        note: "",
        revision: 0,
      };
  base.value = JSON.stringify(draft.value);
  error.value = "";
}
function pick(event: Event) {
  const p = available.value.find((x) => slotKey(x) === (event.target as HTMLSelectElement).value);
  if (p && draft.value) Object.assign(draft.value, { startTime: p.startTime, endTime: p.endTime });
}
async function save() {
  if (busy.value) return;
  busy.value = true;
  const r = removing.value || draft.value!;
  try {
    if (!api) w.write();
    w.manager();
    const i = data.shifts.findIndex((s) => s.id === r.id);
    requireThat(!r.id || data.shifts[i]?.revision === r.revision, "该排班已变化，请重新选择。");
    if (api) {
      const { id, weekday, startTime, endTime, title, location, note, enabled, webRevision, people } = r;
      requireThat(!id || webRevision, "请刷新后核对排班。");
      const row = { id, revision: webRevision! };
      if (removing.value) await api.archive(row);
      else {
        checkShift(source, r);
        const assignees = people.map((id) => {
          const person = byId.value.get(id);
          requireThat(person, "请核对排班人员。");
          return { name: person.name, studentNo: person.studentNo };
        });
        await api.saveSlot(
          { weekday, startTime, endTime, title, location, note, enabled, assignees },
          id ? row : undefined,
        );
      }
      await w.refresh();
    } else if (removing.value) data.shifts.splice(i, 1);
    else {
      checkShift(source, r);
      data.shifts.splice(i < 0 ? data.shifts.length : i, i < 0 ? 0 : 1, {
        ...r,
        id: r.id || data.nextId++,
        revision: r.revision + 1,
      });
    }
    selectedDay.value = r.weekday;
    w.saved("排班管理", removing.value ? "归档排班" : "保存排班", weekdays[r.weekday - 1] + " " + slotKey(r));
    draft.value = removing.value = undefined;
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="work schedule-page">
    <section class="web-card schedule-board" :style="{ '--day-count': state.weekdays.length }">
      <FixedScheduleBoard
        v-if="available.length && state.weekdays.length"
        :slots="slots"
        :periods="available"
        :weekdays="days"
        :preferred-weekday="selectedDay"
        :overview-only="!can"
        @weekday-change="selectedDay = $event"
        @add="(day, key) => edit(day, undefined, key)"
        @edit="selectSlot($event)"
        @archive="selectSlot($event, true)"
      >
        <template #corner>
          <span class="roster-axis"><Clock3 aria-hidden="true" />时段</span>
        </template>
        <template #weekday="{ day }">
          <time
            :datetime="week[day.value - 1]"
            class="roster-date"
            :aria-current="week[day.value - 1] === today ? 'date' : undefined"
          >
            <span>{{ day.label }}</span>
            <b>{{ Number(week[day.value - 1]?.slice(5, 7)) }}/{{ Number(week[day.value - 1]?.slice(8)) }}</b>
          </time>
        </template>
        <template #period="{ period }">
          <span class="roster-period">
            <strong>{{ period.startTime.slice(0, 5) }}</strong>
            <span>{{ period.endTime.slice(0, 5) }}</span>
          </span>
        </template>
        <template #shift="{ shift, day }">
          <span class="event" :class="{ hidden: !shift.enabled || !day.enabled }">
            <small v-if="!shift.enabled || !day.enabled"><EyeOff />签到台隐藏</small>
            <span v-for="person in shift.assignees" :key="person.id" class="event-person">
              <span aria-hidden="true">{{ person.name.trim().slice(0, 1) }}</span
              >{{ person.name }}
            </span>
            <small v-if="!shift.assignees.length">待安排人员</small>
          </span>
        </template>
        <template #daily="{ day, groups }">
          <p v-if="!day?.enabled" class="closed-day">当前星期未开放</p>
          <section v-for="group in groups" :key="group.key" class="day-period">
            <header>
              <h2><Clock3 aria-hidden="true" />{{ group.start }} – {{ group.end }}</h2>
              <button v-if="day?.enabled && can" class="period-add" @click="edit(day.value, undefined, group.key)">
                <Plus aria-hidden="true" />新增排班
              </button>
            </header>
            <div class="day-list">
              <article v-for="(shift, index) in group.shifts" :key="shift.id" class="schedule-slot-card">
                <div class="day-details">
                  <div class="day-people">
                    <small v-if="group.shifts.length > 1" class="group-number">第 {{ index + 1 }} 组</small>
                    <span v-for="person in shift.assignees" :key="person.id" class="event-person">
                      <span aria-hidden="true">{{ person.name.trim().slice(0, 1) }}</span
                      >{{ person.name }}
                    </span>
                    <small v-if="!shift.assignees.length">待安排人员</small>
                    <small v-if="!shift.enabled || !day?.enabled" class="hidden-label"><EyeOff />签到台隐藏</small>
                  </div>
                  <p v-if="shift.note" class="schedule-slot-meta">{{ shift.note }}</p>
                </div>
                <div v-if="can" class="schedule-card-actions">
                  <button
                    class="icon-btn"
                    title="编辑排班"
                    :aria-label="`编辑 ${shift.weekdayName} ${group.start} 第${index + 1}组`"
                    @click="selectSlot(shift)"
                  >
                    <Pencil aria-hidden="true" />
                  </button>
                  <button
                    class="icon-btn"
                    title="归档排班"
                    :aria-label="`归档 ${shift.weekdayName} ${group.start} 第${index + 1}组`"
                    @click="selectSlot(shift, true)"
                  >
                    <Trash2 aria-hidden="true" />
                  </button>
                </div>
              </article>
              <p v-if="!group.shifts.length" class="empty-period">此时段暂无排班</p>
            </div>
          </section>
        </template>
        <template #empty><Plus aria-hidden="true" />新增排班</template>
      </FixedScheduleBoard>
      <p v-else class="blank">{{ can ? "请先在签到台管理中启用值班日和时段。" : "暂无开放的值班时段。" }}</p>
      <small v-if="state.weekdays.length >= 4" class="roster-swipe">
        <ArrowLeftRight aria-hidden="true" />左右滑动查看其他星期
      </small>
    </section>
    <Layer
      v-if="draft"
      :title="draft.id ? '编辑排班' : '新建排班'"
      :dirty="JSON.stringify(draft) !== base"
      drawer
      @close="draft = undefined"
      v-slot="{ cancel }"
    >
      <form class="roster-editor" @submit.prevent="save">
        <div class="fields">
          <label>
            值班日
            <select v-model="draft.weekday">
              <option v-for="d in state.weekdays" :key="d" :value="d">{{ weekdays[d - 1] }}</option>
            </select>
          </label>
          <label>
            值班时段
            <select :value="slotKey(draft)" @change="pick">
              <option v-for="p in available" :key="slotKey(p)">{{ slotKey(p) }}</option>
            </select>
          </label>
        </div>
        <section class="stack roster-people">
          <h3><UsersRound aria-hidden="true" />排班人员</h3>
          <small v-if="!assigned.length">可先建立排班，稍后再安排人员。</small>
          <ScheduleAssigneePicker v-model="assigned" :candidates="options" open />
        </section>
        <label>
          备注
          <textarea v-model.trim="draft.note" maxlength="500" />
        </label>
        <label class="inline roster-visibility">
          <span>在签到台展示<small>隐藏后仍保留排班</small></span>
          <input type="checkbox" role="switch" v-model="draft.enabled" />
        </label>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="cancel">取消</button>
          <button data-button-kind="action">保存</button>
        </footer>
      </form>
    </Layer>
    <Confirm v-if="removing" title="归档这组排班？" danger :error="error" @close="removing = undefined" @confirm="save">
      <p>{{ weekdays[removing.weekday - 1] }} {{ slotKey(removing) }} 将从每周排班和现场展示中移除。</p>
    </Confirm>
  </div>
</template>
<style scoped src="./schedule.css"></style>
