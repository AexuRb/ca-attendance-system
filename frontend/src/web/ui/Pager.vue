<script setup lang="ts">
import { computed, watch } from "vue";
import { ChevronLeft, ChevronRight } from "@lucide/vue";
const page = defineModel<number>({ required: true });
const props = defineProps<{ total: number; size: number }>();
const count = computed(() => Math.max(1, Math.ceil(props.total / props.size)));
watch(
  count,
  (n) => {
    if (page.value > n) page.value = n;
  },
  { immediate: true },
);
</script>
<template>
  <div v-if="total > size" class="pager">
    <span>共 {{ total }} 条</span>
    <button class="icon-btn" aria-label="上一页" :disabled="page <= 1" @click="page--"><ChevronLeft /></button>
    <span>{{ page }} / {{ count }}</span>
    <button class="icon-btn" aria-label="下一页" :disabled="page >= count" @click="page++"><ChevronRight /></button>
  </div>
</template>
