<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useWorkspace } from "../preview/workspace";
import { contains } from "./work";
const id = defineModel<number>({ required: true });
const props = defineProps<{
  includeDisabled?: boolean;
  find?: (keyword: string) => Promise<{ id: number; name: string; studentNo: string; grade?: string }[]>;
  initial?: { id: number; name: string; studentNo: string; grade?: string };
}>();
const { data } = useWorkspace();
const term = ref("");
const emit = defineEmits<{ picked: [person: { id: number; name: string; studentNo: string; grade?: string }] }>();
const results = ref<{ id: number; name: string; studentNo: string; grade?: string }[]>([]);
const failure = ref(false);
watch(term, (value, _, cleanup) => {
  results.value = [];
  failure.value = false;
  if (!props.find || !value) return;
  let active = true;
  const timer = setTimeout(async () => {
    try {
      const rows = await props.find!(value);
      if (active) results.value = rows;
    } catch {
      if (active) failure.value = true;
    }
  }, 220);
  cleanup(() => {
    active = false;
    clearTimeout(timer);
  });
});
const selected = computed(() =>
  props.initial?.id === id.value ? props.initial : data.members.find((m) => m.id === id.value),
);
const choices = computed(() =>
  props.find
    ? results.value
    : data.members.filter(
        (m) => (props.includeDisabled || m.status === "ACTIVE") && contains(term.value, m.name, m.studentNo),
      ),
);
</script>
<template>
  <div class="member-search">
    <div v-if="selected" class="bar note">
      <span>
        <strong>{{ selected.name }}</strong>
        · {{ selected.studentNo }}
      </span>
      <button
        class="link"
        type="button"
        @click="
          id = 0;
          term = '';
        "
      >
        重新选择
      </button>
    </div>
    <template v-else>
      <label>
        选择成员
        <input v-model.trim="term" type="search" placeholder="输入姓名或学号" />
      </label>
      <p v-if="failure" role="alert">查询失败，请重新输入。</p>
      <div v-if="term" class="matches">
        <button
          v-for="m in choices.slice(0, 12)"
          :key="m.id"
          type="button"
          @click="
            id = m.id;
            emit('picked', m);
          "
        >
          {{ m.name }}
          <small>{{ m.studentNo }} · {{ m.grade || "未填年级" }}</small>
        </button>
        <p v-if="!choices.length">未找到符合条件的已建档成员</p>
        <small v-if="choices.length > 12">仅显示前 12 条，请缩小范围。</small>
      </div>
    </template>
  </div>
</template>
<style scoped>
.matches {
  margin-top: 8px;
  border-radius: 12px;
  padding: 6px;
  background: var(--theme-workspace);
  max-height: 200px;
  overflow: auto;
}
.matches button {
  display: flex;
  padding: 10px;
  width: 100%;
  justify-content: space-between;
  flex-wrap: wrap;
}
.matches button:hover {
  background: var(--theme-tint);
}
</style>
