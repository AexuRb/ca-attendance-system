<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import { computed, ref } from "vue";
import { useWorkspace } from "../preview/workspace";
import { revoke } from "../preview/operations";
import { contains, stamp, message } from "../ui/work";
import Confirm from "../ui/Confirm.vue";
const emit = defineEmits<{ changed: [] }>();
const { all = false } = defineProps<{ all?: boolean }>();
const w = useWorkspace(),
  d = w.data;
const ids = ref<string[]>([]),
  query = ref(""),
  error = ref("");
const person = (id: number) => d.members.find((m) => m.id === id);
const visible = computed(() =>
  d.online.filter(
    (s) =>
      s.expires > d.now &&
      (all ? w.role() === "ADMIN" : s.userId === w.who().id) &&
      contains(query.value, s.agent, person(s.userId)?.name, person(s.userId)?.studentNo),
  ),
);
const others = computed(() => visible.value.filter((s) => !s.local).map((s) => s.id));
import { accountApi } from "../api/access";
const account = w.server ? accountApi(w.server) : undefined;
const busy = ref(false);
async function reload() {
  if (!account) return;
  const sessions = await account.sessions(all);
  d.online = sessions.map((s) => ({
    id: s.id,
    userId: s.userId,
    agent: s.agent,
    started: Date.parse(s.started),
    expires: Date.parse(s.expiresAt),
    local: s.current,
  }));
}
void reload().catch((e) => w.notify(message(e)));
async function finish() {
  if (busy.value) return;
  busy.value = true;
  try {
    if (account) {
      for (const id of [...ids.value]) {
        await account.revoke(id);
        d.online = d.online.filter((row) => row.id !== id);
        ids.value = ids.value.filter((key) => key !== id);
      }
    } else revoke(w, ids.value, all);
    ids.value = [];
    emit("changed");
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="web-card stack">
    <header class="bar">
      <h2>
        {{ all ? "全员在线会话" : "登录设备" }}
        <small>{{ visible.length }} 台</small>
      </h2>
      <input v-if="all" type="search" v-model="query" placeholder="姓名、学号或设备" aria-label="查找会话" />
      <button v-else data-button-kind="entry" :disabled="!others.length" @click="ids = others">退出其他设备</button>
    </header>
    <article class="bar note" v-for="s in visible" :key="s.id">
      <div>
        <strong>{{ all ? person(s.userId)?.name + " · " : "" }}{{ s.agent }}</strong>
        <span v-if="s.local && s.userId === w.who().id" class="badge good">当前会话</span>
        <p>登录于 {{ stamp(s.started) }}　到期 {{ stamp(s.expires) }}</p>
      </div>
      <IconAction v-if="all || !s.local" class="danger" label="撤销登录" @click="ids = [s.id]" />
    </article>
    <p class="blank" v-if="!visible.length">暂无匹配的在线会话</p>
    <Confirm
      v-if="ids.length"
      :disabled="busy"
      title="撤销登录？"
      danger
      :error="error"
      @close="
        ids = [];
        error = '';
      "
      @confirm="finish"
    >
      <p>所选 {{ ids.length }} 台设备需要重新登录。签到设备授权保持不变。</p>
    </Confirm>
  </section>
</template>
