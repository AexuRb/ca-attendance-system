<script setup lang="ts" generic="T extends { id: number | string }">
import { computed } from "vue";
import { ChevronLeft, ChevronRight } from "@lucide/vue";

const props = defineProps<{ rows: T[]; current: T }>();
const emit = defineEmits<{ choose: [row: T] }>();
const index = computed(() => props.rows.findIndex(row => row.id === props.current.id));
function move(offset: number) {
  const row = props.rows[index.value + offset];
  if (row) emit("choose", row);
}
</script>
<template>
  <nav v-if="rows.length > 1 && index >= 0" class="bar stepper" aria-label="浏览本页记录">
    <button class="link" :disabled="!index" @click="move(-1)">
      <ChevronLeft />上一条
    </button>
    <small aria-live="polite">本页 {{ index + 1 }} / {{ rows.length }}</small>
    <button class="link" :disabled="index === rows.length - 1" @click="move(1)">
      下一条<ChevronRight />
    </button>
  </nav>
</template>
<style scoped>
.stepper { background: var(--web-group); border-radius: var(--web-inner); padding-inline: 8px; gap: 2px; }
.stepper .link { min-height: 44px; gap: 2px; }
</style>
