<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from "vue";
import { DatabaseBackup, Plus, Upload } from "@lucide/vue";
import { accountApi } from "../api/access";
import { operationsApi } from "../api/operations";
import { ApiError, type Client } from "../api/client";
import { useWorkspace } from "../preview/workspace";
import { contains, message, requireThat, sliced, usePage } from "../ui/work";
import { download } from "../ui/sheet";
import IconAction from "../ui/IconAction.vue";
import Confirm from "../ui/Confirm.vue";
import Pager from "../ui/Pager.vue";

const { client } = defineProps<{ client: Client }>();
const emit = defineEmits<{ restored: [] }>();
const api = operationsApi(client),
  w = useWorkspace(),
  admin = w.role() === "ADMIN";
const files = ref<Awaited<ReturnType<typeof api.backups>>>([]);
const busy = ref(false),
  error = ref(""),
  search = ref(""),
  password = ref(""),
  code = ref(""),
  notice = ref("");
const rows = computed(() => files.value.filter((f) => contains(search.value, f.filename)));
const page = usePage(search);
const action = ref<"下载" | "删除" | "恢复">(),
  name = ref("");
const upload = ref<HTMLInputElement>();
const restoreFile = shallowRef<File>();
const review = shallowRef<Awaited<ReturnType<typeof api.inspect>>>();
const invalid = computed(() => !!(review.value?.phoneCount || review.value?.qqCount));
const clearInvalid = ref(false);
async function refresh() {
  try {
    files.value = await api.backups();
  } catch (e) {
    notice.value = "读取备份记录失败，请刷新。";
  }
}
onMounted(refresh);
async function create() {
  if (busy.value) return;
  busy.value = true;
  notice.value = "";
  try {
    await api.create();
    notice.value = "完整备份已创建。";
    await refresh();
    page.value = 1;
  } catch (e) {
    notice.value = message(e);
  } finally {
    busy.value = false;
  }
}
function close() {
  action.value = undefined;
  restoreFile.value = undefined;
  review.value = undefined;
  name.value = password.value = code.value = error.value = "";
  clearInvalid.value = false;
}
function ask(op: typeof action.value, filename: string, file?: File) {
  if (!admin || busy.value) return;
  close();
  notice.value = "";
  name.value = filename;
  action.value = op;
  restoreFile.value = file;
}
function choose() {
  const input = upload.value!;
  const file = input.files?.[0];
  input.value = "";
  if (file) ask("恢复", file.name, file);
}
async function submit() {
  if (!admin || busy.value || !action.value) return;
  busy.value = true;
  error.value = "";
  try {
    if (review.value && action.value === "恢复") {
      requireThat(code.value === "恢复" && (!invalid.value || clearInvalid.value), "请确认覆盖及联系方式处理。");
      await api.restore(restoreFile.value!, review.value, clearInvalid.value);
      close();
      emit("restored");
      return;
    }
    requireThat(password.value, "请输入当前密码。");
    await accountApi(client).verify(password.value);
    if (action.value === "删除") {
      await api.remove(name.value);
      notice.value = "备份已删除。";
      close();
      await refresh();
      return;
    }
    if (action.value === "下载") {
      download(name.value, await api.download(name.value));
      close();
      return;
    }
    const file =
      restoreFile.value ?? new File([await api.download(name.value)], name.value, { type: "application/zip" });
    review.value = await api.inspect(file);
    restoreFile.value = file;
  } catch (e) {
    if (e instanceof ApiError && e.status === 428) {
      review.value = undefined;
      code.value = "";
      clearInvalid.value = false;
    }
    error.value =
      e instanceof ApiError && e.status === 401
        ? "请核对密码。"
        : e instanceof ApiError && e.status === 400 && action.value === "恢复" && !review.value
          ? "请核对密码和文件，恢复仅支持 SQLite V14 的格式 7 完整备份。"
          : message(e);
  } finally {
    password.value = "";
    busy.value = false;
  }
}
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar">
        <h2><DatabaseBackup />备份记录</h2>
        <div class="tools">
          <template v-if="admin">
            <input ref="upload" hidden type="file" accept=".zip" @change="choose" />
            <button data-button-kind="entry" :disabled="busy" @click="upload?.click()"><Upload />从文件恢复</button>
          </template>
          <button data-button-kind="action" :disabled="busy" @click="create"><Plus />创建备份</button>
        </div>
      </header>
      <p v-if="notice" role="status" class="note">{{ notice }}</p>
      <div class="tools"><input v-model="search" type="search" placeholder="搜索备份文件" aria-label="搜索备份" /></div>
      <div v-if="rows.length" class="grid-scroll record-list">
        <table>
          <thead>
            <tr>
              <th>创建时间</th>
              <th>文件</th>
              <th>大小</th>
              <th v-if="admin">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in sliced(rows, page)" :key="r.filename">
              <td class="primary-cell">{{ new Date(r.createdAt).toLocaleString("zh-CN", { hour12: false }) }}</td>
              <td class="file-cell">{{ r.filename }}</td>
              <td data-field="大小">{{ (r.size / 1024).toFixed(1) }} KB</td>
              <td v-if="admin">
                <div class="actions">
                  <IconAction label="下载" @click="ask('下载', r.filename)" />
                  <IconAction label="恢复" @click="ask('恢复', r.filename)" />
                  <IconAction class="danger" label="删除" @click="ask('删除', r.filename)" />
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="blank">暂无匹配的备份记录</p>
      <Pager v-model="page" :total="rows.length" :size="10" />
    </section>
    <Confirm
      v-if="action"
      :title="action + '备份'"
      :error="error"
      :danger="action === '删除' || !!review"
      :disabled="busy || (review ? code !== '恢复' || (invalid && !clearInvalid) : !password)"
      :action="busy ? '处理中…' : action === '恢复' && !review ? '验证并检查文件' : '确认' + action"
      @close="!busy && close()"
      @confirm="submit"
    >
      <strong>{{ name }}</strong>
      <template v-if="review">
        <p class="note warning">
          即将覆盖当前数据库。系统将先创建安全备份。恢复后所有账号需重新登录，签到设备需重新配对。
        </p>
        <label v-if="invalid" class="inline"
          ><input type="checkbox" v-model="clearInvalid" />同意清空格式异常的 {{ review.phoneCount }} 个手机号和
          {{ review.qqCount }} 个 QQ 号</label
        >
        <label>输入“恢复”确认<input v-model.trim="code" autocomplete="off" /></label>
      </template>
      <template v-else>
        <p v-if="action === '恢复'">仅支持 SQLite V14 的格式 7 完整备份。先检查文件，再确认是否覆盖。</p>
        <p v-if="action === '删除'">该文件将被永久删除。</p>
        <label
          >管理员密码<input type="password" v-model="password" autocomplete="current-password" @keyup.enter="submit"
        /></label>
      </template>
    </Confirm>
  </div>
</template>
