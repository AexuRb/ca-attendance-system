<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { X } from "@lucide/vue";
defineProps<{ title: string; busy?: boolean }>();
defineEmits<{ cancel: [] }>();
const modal = ref<HTMLDialogElement>();
onMounted(() => modal.value?.showModal());
onBeforeUnmount(() => modal.value?.close());
</script>
<template>
  <dialog ref="modal" class="settings-dialog" :aria-label="title" @cancel.prevent="!busy && $emit('cancel')">
    <header>
      <h2><slot name="title">{{ title }}</slot></h2>
      <button type="button" class="mini" aria-label="关闭" :disabled="busy" @click="$emit('cancel')"><X /></button>
    </header>
    <slot />
  </dialog>
</template>
