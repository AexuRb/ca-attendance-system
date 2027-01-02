<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, ref, watch } from "vue";
import { Megaphone, Plus } from "@lucide/vue";
import { useWorkspace } from "../preview/workspace";
import { contains, stamp, localDate, message, requireThat, sliced, usePage } from "../ui/work";
import { noticeState, bulletins, type Notice } from "./affairs";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import Confirm from "../ui/Confirm.vue";
import Pager from "../ui/Pager.vue";
import type { affairsApi } from "../api/affairs";
const { manage = false, api } = defineProps<{ manage?: boolean; api?: ReturnType<typeof affairsApi> }>();
const busy = ref(false);
const w = useWorkspace();
const list = w.data.notices;
const search = ref(""),
  state = ref(""),
  starts = ref(""),
  ends = ref(""),
  error = ref(""),
  base = ref("");
const page = usePage(search, state);
const rows = computed(() =>
  (manage ? list : bulletins(list, w.data.now)).filter(
    (n) => (!state.value || state.value === noticeState(n, w.data.now)) && contains(search.value, n.title, n.content),
  ),
);
const draft = ref<Notice>(),
  reading = ref<Notice>(),
  action = ref(""),
  target = ref<Notice>();
function edit(n?: Notice) {
  draft.value = n
    ? { ...n }
    : {
        id: 0,
        title: "",
        content: "",
        revision: 0,
        state: "DRAFT",
        startsAt: 0,
        endsAt: null,
        publicVisible: false,
        pinned: false,
      };
  starts.value = n ? stamp(n.startsAt).replace(" ", "T") : "";
  ends.value = n?.endsAt ? stamp(n.endsAt).replace(" ", "T") : "";
  base.value = snapshot();
  error.value = "";
}
function snapshot() {
  return JSON.stringify([draft.value, starts.value, ends.value]);
}
function ask(n: Notice, op: string) {
  target.value = n;
  action.value = op;
  error.value = "";
}
async function submit() {
  if (busy.value) return;
  busy.value = true;
  try {
    if (!api) w.write();
    w.manager();
    const n = target.value!;
    const index = list.findIndex((a) => a.id === n.id);
    requireThat(!n.id || list[index]?.revision === n.revision, "公告已更新，请重新打开。");
    if (action.value === "永久删除") {
      w.admin();
      if (api) await api.erase(n);
      list.splice(index, 1);
    } else if (action.value === "撤回") {
      if (api) {
        const { notice, state, publicVisible, revision } = await api.withdraw(n);
        list.splice(index, 1, { ...notice, state, publicVisible, revision });
      } else {
        n.state = "WITHDRAWN";
        n.revision++;
      }
    } else {
      const startsAt = starts.value ? localDate(starts.value) : Date.now();
      const endsAt = ends.value ? localDate(ends.value) : null;
      requireThat(n.title.trim() && n.content.trim(), "请填写公告标题和正文。");
      requireThat(!endsAt || endsAt > startsAt, "结束时间须晚于发布时间。");
      const item: Notice = {
        ...n,
        startsAt,
        endsAt,
        id: n.id || (api ? 0 : w.data.nextId++),
        revision: n.revision + 1,
        state: action.value === "发布" ? "PUBLISHED" : "DRAFT",
      };
      if (api) {
        const { notice, state, publicVisible, revision } = await api.publish({
          ...item,
          id: n.id,
          revision: n.revision,
        });
        Object.assign(item, notice, { state, publicVisible, revision });
      }
      if (n.id) list.splice(index, 1);
      list.unshift(item);
    }
    w.data.now = Date.now();
    w.saved("公告管理", action.value, n.title);
    action.value = "";
    target.value = draft.value = undefined;
  } catch (e) {
    error.value = message(e);
    if (draft.value) action.value = "";
  } finally {
    busy.value = false;
  }
}
watch(rows, (list) => {
  if (reading.value) reading.value = list.find((n) => n.id === reading.value?.id);
});
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar">
        <h2>
          <Megaphone />
          {{ manage ? "公告列表" : "协会公告" }}
        </h2>
        <div class="tools" :class="{ 'manage-tools': manage }">
          <input v-model="search" type="search" placeholder="搜索公告" aria-label="搜索公告" />
          <select v-if="manage" v-model="state" aria-label="发布状态">
            <option value="">全部状态</option>
            <option v-for="s in ['草稿', '待发布', '发布中', '已结束', '已撤回']" :key="s">{{ s }}</option>
          </select>
          <PageAction>
            <button v-if="manage" data-button-kind="action" @click="edit()">
              <Plus />
              写公告
            </button>
          </PageAction>
        </div>
      </header>
      <article v-for="n in sliced(rows, page, 8)" :key="n.id" class="bar notice-row">
        <div class="stack">
          <div class="inline">
            <span v-if="n.pinned" class="badge warn">置顶</span>
            <button class="link" @click="reading = n">{{ n.title }}</button>
          </div>
          <p class="excerpt">{{ n.content }}</p>
          <div class="inline">
            <small>{{ stamp(n.startsAt) }}{{ n.endsAt ? " 至 " + stamp(n.endsAt) : "" }}</small>
            <template v-if="manage">
              <span class="badge">{{ noticeState(n, w.data.now) }}</span>
            </template>
          </div>
        </div>
        <div v-if="manage" class="actions">
          <IconAction label="编辑" @click="edit(n)" />
          <IconAction v-if="n.state === 'PUBLISHED'" label="撤回" @click="ask(n, '撤回')" />
          <IconAction v-if="w.role() === 'ADMIN'" class="danger" label="永久删除" @click="ask(n, '永久删除')" />
        </div>
      </article>
      <p v-if="!rows.length" class="blank">暂无公告</p>
      <Pager v-model="page" :total="rows.length" :size="8" />
    </section>
    <Layer
      drawer
      v-if="reading && (manage || rows.some((n) => n.id === reading?.id))"
      :title="reading.title"
      @close="reading = undefined"
    >
      <RecordStepper :rows="sliced(rows, page, 8)" :current="reading" @choose="reading = $event" />
      <small>{{ stamp(reading.startsAt) }}</small>
      <p style="white-space: pre-wrap">{{ reading.content }}</p>
    </Layer>
    <Layer
      v-if="draft"
      :title="draft.id ? '编辑公告' : '写公告'"
      drawer
      :dirty="base !== snapshot()"
      @close="draft = undefined"
      v-slot="{ cancel }"
    >
      <form @submit.prevent="ask(draft, '发布')">
        <label>
          公告标题
          <input v-model.trim="draft.title" maxlength="120" required />
        </label>
        <label>
          正文
          <textarea rows="8" v-model.trim="draft.content" maxlength="10000" required />
        </label>
        <label>
          发布时间 · 留空立即发布
          <input v-model="starts" type="datetime-local" />
        </label>
        <label>
          结束时间 · 留空长期有效
          <input v-model="ends" type="datetime-local" />
        </label>
        <label class="inline">
          <input v-model="draft.pinned" type="checkbox" />
          置顶
        </label>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="cancel">取消</button>
          <button
            type="button"
            data-button-kind="entry"
            @click="
              ask(draft, '保存草稿');
              if (!draft.id) submit();
            "
          >
            保存草稿
          </button>
          <button data-button-kind="action">发布</button>
        </footer>
      </form>
    </Layer>
    <Confirm
      v-if="action && target"
      :title="action + '这条公告？'"
      :danger="action !== '发布'"
      :error="error"
      @close="action = ''"
      :disabled="busy"
      @confirm="submit"
    >
      <p>
        {{ target.title }} ·
        {{ action === "发布" ? "公告生效后，成员可登录系统阅读" : "操作后公告将不再展示。" }}
      </p>
    </Confirm>
  </div>
</template>
<style scoped>
.bar .manage-tools {
  flex: 1 1 480px;
  justify-content: end;
}
.notice-row {
  border-top: 1px solid var(--soft-line);
  padding: 18px 0 4px;
}
.notice-row .excerpt {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.notice-row .stack {
  flex: 1 1 340px;
  gap: 6px;
  min-width: 0;
}
.notice-row .link {
  font-size: 15px;
  overflow-wrap: anywhere;
  text-align: left;
}
</style>
