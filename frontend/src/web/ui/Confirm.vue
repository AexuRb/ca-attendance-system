<script setup lang="ts">
import Layer from "./Layer.vue";
defineProps<{ title: string; action?: string; danger?: boolean; error?: string; disabled?: boolean }>();
defineEmits<{ close: []; confirm: [] }>();
</script>
<template>
  <Layer :title="title" @close="$emit('close')">
    <slot />
    <p v-if="error" role="alert">{{ error }}</p>
    <footer>
      <button data-button-kind="entry" @click="$emit('close')">取消</button>
      <button data-button-kind="action" :class="{ danger }" :disabled="disabled" @click="$emit('confirm')">
        {{ action || "确认" }}
      </button>
    </footer>
  </Layer>
</template>
