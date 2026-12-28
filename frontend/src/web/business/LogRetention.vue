<script setup lang="ts">
import { computed, ref } from "vue";
import { Settings2 } from "@lucide/vue";
import { operationsApi, type Maintenance } from "../api/operations";
import { accountApi } from "../api/access";
import { useWorkspace } from "../preview/workspace";
import { message } from "../ui/work";
import Layer from "../ui/Layer.vue";
import Confirm from "../ui/Confirm.vue";

const emit = defineEmits<{ saved: [] }>();
const w = useWorkspace();
const api = operationsApi(w.server!);
const draft = ref<Maintenance>();
const busy = ref(false),
  confirming = ref(false),
  password = ref(""),
  error = ref("");
const initial = ref("");
const dirty = computed(() => !!draft.value && JSON.stringify(draft.value.value) !== initial.value);

async function open() {
  busy.value = true;
  error.value = "";
  try {
    draft.value = await api.policy();
    initial.value = JSON.stringify(draft.value.value);
  } catch (e) {
    w.notify(message(e));
  } finally {
    busy.value = false;
  }
}
function cancel() {
  if (busy.value) return;
  confirming.value = false;
  password.value = error.value = "";
}
async function save() {
  if (!draft.value || busy.value || !password.value) return;
  busy.value = true;
  try {
    await accountApi(w.server!).verify(password.value);
    const saved = await api.update(draft.value);
    w.data.policy = saved.value;
    draft.value = undefined;
    confirming.value = false;
    w.notify("日志保留策略已保存");
    emit("saved");
  } catch (e) {
    error.value = message(e);
  } finally {
    password.value = "";
    busy.value = false;
  }
}
</script>
<template>
  <button data-button-kind="entry" :disabled="busy" @click="open"><Settings2 />日志保留</button>
  <Layer v-if="draft" title="日志保留" :dirty="dirty" @close="draft = undefined">
    <form @submit.prevent="confirming = true">
      <label
        >登录与会话记录（天）<input type="number" required min="0" max="3650" v-model.number="draft.value.logDays"
      /></label>
      <label
        >普通业务日志（天）<input type="number" required min="0" max="3650" v-model.number="draft.value.businessDays"
      /></label>
      <p>填 0 长期保留，或填写 30 至 3650 天。账号与权限、设备授权、系统设置、备份恢复和清理记录长期保留。</p>
      <p>每天检查过期日志，清理前先备份。备份失败时跳过清理。已生成的备份仍包含当时的日志。</p>
      <footer>
        <button
          type="button"
          class="link"
          @click="
            draft.value.logDays = 365;
            draft.value.businessDays = 1095;
          "
        >
          采用推荐值
        </button>
        <button
          data-button-kind="action"
          :disabled="!dirty || busy || [draft.value.logDays, draft.value.businessDays].some((v) => v > 0 && v < 30)"
        >
          保存策略
        </button>
      </footer>
    </form>
    <Confirm
      v-if="confirming"
      title="确认修改日志保留策略？"
      danger
      :error="error"
      :disabled="busy || !password"
      @confirm="save"
      @close="cancel"
    >
      <p>
        登录与会话记录{{ draft.value.logDays ? "保留 " + draft.value.logDays + " 天" : "长期保留" }}，普通业务日志{{
          draft.value.businessDays ? "保留 " + draft.value.businessDays + " 天" : "长期保留"
        }}。
      </p>
      <p v-if="draft.value.logDays || draft.value.businessDays">下次清理时将删除超期记录。</p>
      <label>管理员密码<input type="password" v-model="password" autocomplete="current-password" /></label>
    </Confirm>
  </Layer>
</template>
