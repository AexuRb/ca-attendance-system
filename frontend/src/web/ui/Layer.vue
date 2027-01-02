<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { X } from "@lucide/vue";

const props = defineProps<{ title: string; drawer?: boolean; dirty?: boolean; wide?: boolean }>();
const emit = defineEmits<{ close: [] }>();
const el = ref<HTMLDialogElement>();
const discard = ref<HTMLDialogElement>();
function close() {
  if (props.dirty) discard.value?.showModal();
  else emit("close");
}
function warn(event: BeforeUnloadEvent) {
  if (props.dirty) event.preventDefault();
}
onMounted(() => {
  el.value?.showModal();
  window.addEventListener("beforeunload", warn);
});
onBeforeUnmount(() => {
  discard.value?.close();
  el.value?.close();
  window.removeEventListener("beforeunload", warn);
});
</script>

<template>
  <dialog ref="el" class="work layer" :class="{ drawer, wide }" :aria-label="title" @cancel.prevent="close">
    <header class="bar">
      <h2>{{ title }}</h2>
      <button class="icon-btn" type="button" aria-label="关闭" @click="close"><X /></button>
    </header>
    <slot :cancel="close" />
    <dialog ref="discard" class="work layer" aria-label="放弃未保存的修改？">
      <h2>放弃未保存的修改？</h2>
      <p>关闭后将丢失刚才填写的内容。</p>
      <footer>
        <button data-button-kind="entry" @click="discard?.close()">继续编辑</button>
        <button data-button-kind="action" class="danger" @click="emit('close')">放弃修改</button>
      </footer>
    </dialog>
  </dialog>
</template>
