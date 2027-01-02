<script setup lang="ts">
import { ref } from "vue";
import { useWorkspace } from "../preview/workspace";
import { message, requireThat } from "../ui/work";
import Layer from "../ui/Layer.vue";
import Confirm from "../ui/Confirm.vue";
const { logs = false } = defineProps<{ logs?: boolean }>();
const w = useWorkspace(),
  d = w.data;
const field = logs ? "logDays" : "backupHours",
  title = logs ? "日志保留" : "自动备份";
const opened = ref(false),
  value = ref(0),
  confirm = ref(false),
  error = ref(""),
  initial = ref("");
function open() {
  initial.value = JSON.stringify(d.policy);
  value.value = d.policy[field];
  error.value = "";
  opened.value = true;
}
function submit() {
  try {
    w.admin();
    requireThat(JSON.stringify(d.policy) === initial.value, "策略已更新，请重新核对。");
    requireThat(
      Number.isInteger(value.value) &&
        (value.value === 0 || (value.value >= (logs ? 30 : 1) && value.value <= (logs ? 3650 : 720))),
      "请核对有效范围。",
    );
    d.policy[field] = value.value;
    w.saved("系统维护", "修改" + title, String(value.value));
    confirm.value = opened.value = false;
  } catch (e) {
    error.value = message(e);
    confirm.value = false;
  }
}
</script>
<template>
  <button data-button-kind="entry" @click="open">{{ title }}</button>
  <Layer v-if="opened" :title="title" :dirty="value !== d.policy[field]" @close="opened = false">
    <form @submit.prevent="w.verify('修改' + title, () => (confirm = true))">
      <label>
        {{ logs ? "保留天数" : "间隔小时" }}
        <input v-model.number="value" type="number" required min="0" :max="logs ? 3650 : 720" />
      </label>
      <small>
        {{ logs ? "保留 30 至 3650 天，清理前自动备份。" : "每 1 至 720 小时备份一次。" }}填 0
        关闭。当前仅保存预览设置。
      </small>
      <p v-if="error" role="alert">{{ error }}</p>
      <footer><button data-button-kind="action" :disabled="value === d.policy[field]">保存</button></footer>
    </form>
  </Layer>
  <Confirm
    v-if="confirm"
    :title="'确认修改' + title + '？'"
    :danger="logs"
    @close="confirm = false"
    @confirm="submit"
  >
    <p>{{ value ? value + (logs ? " 天" : " 小时") : "关闭任务" }}</p>
  </Confirm>
</template>
