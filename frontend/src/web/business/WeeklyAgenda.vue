<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { CalendarDays, ChevronRight, GraduationCap } from "@lucide/vue";
import { timeKey } from "../ui/work";
import { phase, preferredDay, type AgendaDay, type AgendaEntry } from "./weekAgenda";

const props = defineProps<{ week: AgendaDay[]; today: string; now: number }>();
const emit = defineEmits<{ training: [id: number] }>();
const picked = ref<string>();
watch(
  () => props.today,
  () => {
    picked.value = undefined;
  },
);
const selected = computed(() => {
  const date = picked.value ?? preferredDay(props.week, props.today);
  return props.week.find((day) => day.date === date)!;
});
const clock = computed(() => timeKey(props.now));
const month = (date: string) => Number(date.slice(5, 7));
const dayNumber = (date: string) => Number(date.slice(8));
const fullDate = (day: AgendaDay) => month(day.date) + "月" + dayNumber(day.date) + "日";
const entries = computed(() =>
  selected.value.entries.map((item) => ({
    ...item,
    status: phase(item, props.today, clock.value),
  })),
);
const empty = computed(() =>
  selected.value.date === props.today && !props.week.some((day) => day.date > props.today && day.entries.length)
    ? "本周暂无后续安排"
    : "当日暂无安排",
);
const reminder = computed(() => {
  for (const day of props.week) {
    const next = day.entries.find((item) => item.course && phase(item, props.today, clock.value) === "未开始");
    if (next?.course) return day.date === selected.value.date ? null : { day, course: next.course };
  }
  return null;
});

function describe(day: AgendaDay) {
  return [
    fullDate(day),
    day.label,
    day.date === props.today && "今天",
    day.hasDuty && "值班",
    day.trainingCount && day.trainingCount + "场培训",
    !day.entries.length && "无安排",
  ]
    .filter(Boolean)
    .join("，");
}
function timeLabel(item: AgendaEntry) {
  if (item.start && item.end) return item.start + " – " + item.end;
  if (item.start) return item.start + " 开始";
  return item.end ? item.end + " 结束" : "时间待定";
}
</script>

<template>
  <section class="web-card stack agenda" aria-label="本周安排">
    <header class="bar">
      <h2><CalendarDays />本周安排</h2>
      <small>{{ selected.date.slice(0, 4) }}年{{ month(selected.date) }}月</small>
    </header>
    <div class="dates" role="group" aria-label="选择本周日期">
      <button
        v-for="day in week"
        :key="day.date"
        type="button"
        class="date"
        :aria-label="describe(day)"
        :aria-pressed="day.date === selected.date"
        :aria-current="day.date === today ? 'date' : undefined"
        @click="picked = day.date"
      >
        <span>{{ day.label.slice(-1) }}</span>
        <time :datetime="day.date">{{ dayNumber(day.date) }}</time>
        <span class="dots" aria-hidden="true">
          <i v-if="day.hasDuty"></i><i v-if="day.trainingCount" class="training"></i>
        </span>
      </button>
    </div>
    <div aria-live="polite" aria-atomic="true">
      <div :key="selected.date" class="details">
        <h3>{{ selected.date === today ? "今天" : selected.label }} · {{ fullDate(selected) }}</h3>
        <p v-if="!entries.length" class="empty">{{ empty }}</p>
        <component
          :is="item.course ? 'button' : 'div'"
          v-for="item in entries"
          :key="item.course ? 'course-' + item.course.id : item.start"
          class="event"
          :class="{ training: item.course, past: item.status === '已结束' }"
          @click="item.course && emit('training', item.course.id)"
        >
          <span class="event-info">
            <strong>{{ item.course?.title || "协会值班" }}</strong>
            <small>{{ timeLabel(item) }}<template v-if="item.course?.location"> · {{ item.course.location }}</template></small>
          </span>
          <span v-if="item.status" class="state" :class="{ active: item.status === '进行中' }">{{ item.status }}</span>
          <ChevronRight v-if="item.course" aria-label="查看培训" />
        </component>
      </div>
    </div>
    <button v-if="reminder" class="reminder" type="button" @click="picked = reminder.day.date">
      <GraduationCap aria-hidden="true" />
      <span>{{ reminder.day.date === today ? "今天" : reminder.day.label }}培训 · {{ reminder.course.title }}</span>
      <ChevronRight aria-hidden="true" />
    </button>
  </section>
</template>

<style scoped>
.agenda {
  --duty: #3283ec;
  --training: #ed8a21;
  --marker: var(--duty);
  container: agenda / inline-size;
}
.agenda h2 {
  font-size: 17px;
  gap: 7px;
}
.agenda h2 svg {
  color: var(--theme-accent);
  background: var(--theme-tint);
  width: 26px;
  height: 26px;
  border-radius: 8px;
  padding: 4px;
}
.dates {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  padding: 3px 0 15px;
  border-bottom: 1px solid var(--soft-line);
}
.agenda .date {
  display: grid;
  justify-items: center;
  gap: 5px;
  padding: 0;
  min-width: 0;
  color: var(--theme-muted);
  background: transparent;
  font-size: 13px;
}
.date time {
  width: min(12cqi, 34px);
  aspect-ratio: 1;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-size: 16px;
  font-weight: 500;
  color: var(--theme-ink);
}
.date:hover time,
.date[aria-pressed="true"] time {
  color: var(--theme-accent);
  background: var(--theme-tint);
  font-weight: 650;
}
.date[aria-pressed="true"] {
  color: var(--theme-accent);
  font-weight: 600;
}
.date[aria-current="date"] time {
  background: var(--theme-accent);
  color: white;
  font-weight: 600;
}
.dots {
  height: 5px;
  display: flex;
  gap: 3px;
}
.training {
  --marker: var(--training);
}
.dots i {
  width: 5px;
  border-radius: 50%;
  background: var(--marker);
}
.details {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 10px;
}
.details h3 {
  font-size: 14px;
}
.agenda .event,
.agenda .reminder {
  display: flex;
  align-items: center;
  text-align: left;
  width: 100%;
  gap: 8px;
  padding: 5px 0;
  background: transparent;
  color: var(--theme-ink);
  overflow-wrap: anywhere;
}
.event::before {
  content: "";
  align-self: stretch;
  flex: none;
  width: 4px;
  border-radius: 4px;
  background: var(--marker);
}
.event-info {
  display: grid;
  gap: 2px;
  min-width: 0;
  flex: 1;
  padding-left: 2px;
}
.event-info strong {
  font-size: 15px;
}
.event-info small {
  line-height: 1.45;
}
.agenda .event.past,
.state,
.agenda button > svg:last-child {
  color: var(--theme-muted);
}
.event.past::before {
  opacity: 0.5;
}
.state {
  font-size: 12px;
  white-space: nowrap;
}
.state.active {
  color: var(--theme-accent);
  font-weight: 600;
}
.agenda button > svg:last-child {
  width: 15px;
  height: 15px;
  flex: none;
}
.agenda .reminder {
  border-top: 1px solid var(--soft-line);
  border-radius: 0;
  padding: 13px 0 0;
  font-size: 13px;
}
.reminder svg:first-child {
  color: var(--training);
  width: 18px;
  height: 18px;
  flex: none;
}
.reminder span {
  flex: 1;
  min-width: 0;
}
.agenda button:is(.event, .reminder):is(:hover, :focus-visible) {
  color: var(--theme-accent);
}
.empty {
  padding: 14px 0;
  text-align: center;
}
@media (prefers-reduced-motion: no-preference) {
  .details {
    animation: day-in 180ms var(--web-ease);
  }
  .date time {
    transition:
      background-color 180ms var(--web-ease),
      color 180ms var(--web-ease);
  }
}
@keyframes day-in {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
