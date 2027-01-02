<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { ref, computed } from "vue";
import { DatabaseBackup, Plus } from "@lucide/vue";
import { useWorkspace } from "../preview/workspace";
import type { Archives } from "../preview/operations";
import { download } from "../ui/sheet";
import { message, requireThat, sliced, usePage, contains } from "../ui/work";
import Pager from "../ui/Pager.vue";
import RetentionControl from "./RetentionControl.vue";
import Confirm from "../ui/Confirm.vue";
const { backups } = defineProps<{ backups: Archives }>();
const w = useWorkspace(),
  admin = w.role() === "ADMIN";
const search = ref(""),
  action = ref(""),
  name = ref(""),
  error = ref(""),
  code = ref("");
const selected = computed(() => backups.files.find((f) => f.name === name.value));
const rows = computed(() => backups.files.filter((f) => contains(search.value, f.name, f.kind)));
const page = usePage(search);
const info = computed(() => {
  if (!admin || !selected.value) return "";
  const { members, duties, sessions, notices } = JSON.parse(selected.value.payload);
  return (
    "成员 " +
    members.length +
    " 人 · 值班 " +
    duties.length +
    " 条 · 培训 " +
    sessions.length +
    " 场 · 公告 " +
    notices.length +
    " 条"
  );
});
function ask(file: string, op: string) {
  w.admin();
  w.verify(op + "预览备份", () => {
    name.value = file;
    action.value = op;
    code.value = error.value = "";
  });
}
function submit() {
  try {
    w.admin();
    const row = selected.value;
    requireThat(row, "备份不可用。");
    if (action.value === "恢复") {
      requireThat(code.value === "恢复", "请输入“恢复”确认。");
      backups.restore(row.name);
    } else if (action.value === "删除") {
      backups.files.splice(backups.files.indexOf(row), 1);
      w.saved("备份与恢复", "删除备份", row.name);
    } else {
      download(row.name, new Blob([row.payload], { type: "application/json" }));
      w.saved("备份与恢复", "下载备份", row.name);
    }
    action.value = "";
  } catch (e) {
    error.value = message(e);
  }
}
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar">
        <h2>
          <DatabaseBackup />
          备份记录
        </h2>
        <div class="tools">
          <template v-if="admin">
            <RetentionControl />
            <button data-button-kind="entry" @click="w.navigate('MAINTENANCE')">数据一致性检查</button>
          </template>
          <PageAction>
            <button data-button-kind="action" @click="backups.create()">
              <Plus />
              创建备份
            </button>
          </PageAction>
        </div>
      </header>
      <p class="note">
        本机体验仅保存当前页面的业务数据快照。刷新即清空。{{
          admin ? "可下载预览 JSON 或从下方记录模拟恢复。请勿上传真实备份。" : ""
        }}
      </p>
      <div class="tools">
        <input v-model="search" type="search" placeholder="搜索文件或来源" aria-label="搜索备份" />
      </div>
      <div v-if="rows.length" class="grid-scroll record-list">
        <table>
          <thead>
            <tr>
              <th>创建时间</th>
              <th>文件</th>
              <th>来源</th>
              <th>大小</th>
              <th v-if="admin">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in sliced(rows, page)" :key="r.name">
              <td class="primary-cell">{{ r.time }}</td>
              <td class="file-cell">{{ r.name }}</td>
              <td data-field="来源">{{ r.kind }}</td>
              <td data-field="大小">{{ (r.bytes / 1024).toFixed(1) }} KB</td>
              <td v-if="admin">
                <div class="actions">
                  <IconAction label="下载" @click="ask(r.name, '下载')" />
                  <IconAction label="恢复" @click="ask(r.name, '恢复')" />
                  <IconAction class="danger" label="删除" @click="ask(r.name, '删除')" />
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
      :title="action + '备份？'"
      :danger="action !== '下载'"
      :action="'确认' + action"
      :error="error"
      @close="action = ''"
      @confirm="submit"
    >
      <strong>{{ name }}</strong>
      <p>{{ info }}</p>
      <template v-if="action === '恢复'">
        <p class="note warning">
          将先保存恢复前快照，再覆盖预览业务记录与维护策略。模拟会话和设备授权将清除，需重新登录。外观及安全设置不变。
        </p>
        <label>
          输入“恢复”确认
          <input v-model.trim="code" />
        </label>
      </template>
    </Confirm>
  </div>
</template>
