<script setup lang="ts">
import { computed, ref } from "vue";
import { useWorkspace } from "../preview/workspace";
import Confirm from "../ui/Confirm.vue";
const { first = false } = defineProps<{ first?: boolean }>();
const emit = defineEmits<{ done: [] }>();
import { accountApi } from "../api/access";
import { message } from "../ui/work";
const w = useWorkspace();
const current = ref(""),
  next = ref(""),
  repeated = ref(""),
  busy = ref(false);
const scenario = ref("pass"),
  confirm = ref(false),
  error = ref("");
defineExpose({ dirty: computed(() => !!(current.value || next.value || repeated.value)) });
function submit() {
  if (w.server) {
    error.value =
      next.value !== repeated.value
        ? "两次输入的新密码不一致。"
        : current.value === next.value
          ? "新密码不能与原密码相同。"
          : "";
    confirm.value = !error.value;
    return;
  }
  error.value =
    scenario.value === "short"
      ? "新密码长度不足。"
      : scenario.value === "different"
        ? "两次输入的新密码不一致。"
        : scenario.value === "old"
          ? "原密码不正确。"
          : "";
  if (!error.value) confirm.value = true;
}
async function change() {
  if (w.server) {
    if (busy.value) return;
    busy.value = true;
    try {
      await accountApi(w.server).change(current.value, next.value);
      emit("done");
    } catch (e) {
      error.value = message(e);
    } finally {
      busy.value = confirm.value = false;
    }
    return;
  }
  const user = w.who();
  user.mustChangePassword = false;
  user.revision++;
  w.data.online = w.data.online.filter((s) => s.userId !== user.id);
  w.audit("账号安全", "修改密码", "模拟操作");
  confirm.value = false;
  emit("done");
}
</script>
<template>
  <form @submit.prevent="submit">
    <h2>{{ first ? "首次登录，请修改密码" : "修改登录密码" }}</h2>
    <p>
      新密码至少 {{ w.data.rules.passwordLength }} 位，最长 64 个字符，最多 72 个 UTF-8
      字节。修改后需在所有设备重新登录。
    </p>
    <template v-if="w.server">
      <label
        >原密码<input type="password" v-model="current" required maxlength="128" autocomplete="current-password"
      /></label>
      <label
        >新密码<input
          type="password"
          v-model="next"
          required
          :minlength="w.data.rules.passwordLength"
          maxlength="64"
          autocomplete="new-password"
      /></label>
      <label
        >确认密码<input type="password" v-model="repeated" required maxlength="64" autocomplete="new-password"
      /></label>
    </template>
    <template v-else>
      <div class="password-sample">
        <span>原密码</span>
        <output>••••••••</output>
        <span>新密码</span>
        <output>{{ scenario === "short" ? "••••" : "••••••••••••" }}</output>
        <span>确认密码</span>
        <output>{{ scenario === "short" ? "••••" : scenario === "different" ? "••••••••" : "••••••••••••" }}</output>
      </div>
      <label>
        预览验证结果
        <select aria-label="改密场景" v-model="scenario">
          <option value="pass">原密码正确，两次新密码一致</option>
          <option value="old">原密码错误</option>
          <option value="short">新密码过短</option>
          <option value="different">确认密码不一致</option>
        </select>
      </label>
      <small>本地演示不接收任何密码。</small>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
    <footer>
      <button data-button-kind="action" :disabled="busy">{{ w.server ? "修改密码" : "模拟修改密码" }}</button>
    </footer>
    <Confirm
      v-if="confirm"
      :disabled="busy"
      title="修改密码并退出所有设备？"
      action="确认修改"
      danger
      @close="confirm = false"
      @confirm="change"
    >
      <p v-if="!w.server">只对当前内存预览生效。</p>
    </Confirm>
  </form>
</template>
<style scoped>
.password-sample {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  gap: 12px 18px;
}
.password-sample output {
  letter-spacing: 2px;
  border-radius: 12px;
  padding: 10px 14px;
  background: var(--theme-workspace);
  overflow: hidden;
}
</style>
