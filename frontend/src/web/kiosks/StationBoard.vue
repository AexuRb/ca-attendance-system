<script setup lang="ts">
import { computed, ref, watch, inject } from "vue";
import { CalendarDays, CalendarClock, UsersRound } from "@lucide/vue";
import { weekSlots } from "../business/shifts";
import { workspaceKey } from "../preview/workspace";
const data = inject(workspaceKey, null)?.data;

const props = defineProps<{
  board?: { present: { total: number }; week: { date: string; start: string; end: string; names: string[] }[] };
  names: string[];
  date: string;
  clock: string;
}>();
const weekday = computed(() => (new Date(props.date + "T00:00:00Z").getUTCDay() + 6) % 7);
const selected = ref(weekday.value);
watch(weekday, (value) => (selected.value = value));
const slotsByDay = computed(() => {
  if (data) return weekSlots(data.shifts, data.members);
  const days: ReturnType<typeof weekSlots> = Array.from({ length: 7 }, () => []);
  props.board?.week.forEach((s, id) => {
    const day = (new Date(s.date + "T00:00:00Z").getUTCDay() + 6) % 7;
    if (s.start && s.end) days[day]?.push({ id, start: s.start.slice(0, 5), end: s.end.slice(0, 5), names: s.names });
  });
  return days;
});
const days = computed(() =>
  slotsByDay.value.map((slots, i) => {
    const date = new Date(props.date + "T00:00:00Z");
    date.setUTCDate(date.getUTCDate() - weekday.value + i);
    return {
      day: "周" + "一二三四五六日"[i],
      date: date.getUTCMonth() + 1 + "/" + date.getUTCDate(),
      total: slots.reduce((sum, slot) => sum + slot.names.length, 0),
      slots,
    };
  }),
);
const day = computed(() => days.value[selected.value]!);
const today = computed(() => selected.value === weekday.value);
function phase(index: number) {
  if (!today.value) return "";
  const hour = props.clock.slice(0, 5);
  const slots = day.value.slots;
  const slot = slots[index]!;
  if (hour >= slot.end) return "已结束";
  if (hour >= slot.start) return "当前时段";
  return slots.findIndex((s) => s.start > hour) === index ? "下一时段" : "";
}
</script>
<template>
  <section class="board-panel presence">
    <h2>
      <UsersRound />当前在场 <small>{{ board?.present.total ?? names.length }} 人</small>
    </h2>
    <div v-if="names.length" class="name-list">
      <span v-for="(name, i) in names" :key="i">{{ name }}</span>
    </div>
    <p v-else>{{ board?.present.total ? "在场人员已列入当前排班" : "暂无在场人员" }}</p>
  </section>
  <section class="board-panel rota">
    <header>
      <h2><CalendarClock />{{ today ? "今日" : day.day }}值班排班</h2>
      <button v-if="!today" type="button" @click="selected = weekday">回到今天</button>
    </header>
    <div v-if="day.slots.length" class="slots">
      <div v-for="(slot, i) in day.slots" :key="slot.id" :data-phase="phase(i)">
        <div>
          <time>{{ slot.start }} – {{ slot.end }}</time
          ><small>{{ phase(i) }}</small>
        </div>
        <strong>{{ slot.names.join("　") }}</strong>
      </div>
    </div>
    <p v-else class="no-shifts">{{ today ? "今日" : "当日" }}暂无排班</p>
    <h2><CalendarDays />本周排班概览</h2>
    <div class="days">
      <button
        v-for="(item, i) in days"
        :key="i"
        :aria-pressed="selected === i"
        :aria-current="i === weekday ? 'date' : undefined"
        @click="selected = i"
      >
        <span
          >{{ i === weekday ? "今天" : item.day }} <small>{{ item.date }}</small></span
        >
        <strong>{{ item.total }} <small>人次</small></strong>
      </button>
    </div>
  </section>
</template>
