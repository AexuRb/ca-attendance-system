<script setup lang="ts">
import { nextTick, ref } from "vue";
import { ArrowDown, ArrowLeft, ArrowUp, LockKeyhole, Plus, Save, Trash2 } from "@lucide/vue";
import type { CreditsSetting } from "../../shared/config/acknowledgements";

const props = defineProps<{ developer: string; admin: boolean; editing: boolean; busy: boolean; changed: boolean; error: string }>();
const model = defineModel<CreditsSetting>({ required: true });
const emit = defineEmits<{ edit: []; back: []; save: [] }>();
const preview = ref(false);
const editor = ref<HTMLFormElement>();
let clicks = 0, last = 0;
function activate() {
  if (!props.admin || props.editing) return;
  const now = Date.now();
  clicks = now - last > 2000 ? 1 : clicks + 1;
  last = now;
  if (clicks === 5) {
    clicks = 0;
    emit("edit");
  }
}
async function add() {
  if (model.value.contributors.length >= 200) return;
  model.value.contributors.push({ name: "", contribution: "" });
  await nextTick();
  const inputs = editor.value?.querySelectorAll("input");
  inputs?.item(inputs.length - 1)?.focus();
}
function move(index: number, direction: number) {
  const list = model.value.contributors;
  const next = index + direction;
  if (index < 1 || next < 1 || next >= list.length) return;
  const [entry] = list.splice(index, 1);
  if (entry) list.splice(next, 0, entry);
}
</script>

<template>
  <form v-if="editing && admin" ref="editor" class="web-card credits-editor" @submit.prevent="emit('save')">
    <header>
      <button type="button" class="subtle" :disabled="busy" @click="emit('back')"><ArrowLeft />返回关于系统</button>
      <button data-button-kind="action" :disabled="busy || !changed"><Save />保存鸣谢</button>
    </header>
    <p>{{ model.intro }}</p>
    <fieldset :disabled="busy">
      <div v-for="(entry,i) in model.contributors" :key="i" class="credit-row">
        <template v-if="i === 0">
          <strong>{{ entry.name }}</strong><span>{{ entry.contribution }}</span>
          <small><LockKeyhole />固定保留</small>
        </template>
        <template v-else>
          <label>职务与姓名<input v-model.trim="entry.name" required maxlength="100" /></label>
          <label>贡献<textarea v-model.trim="entry.contribution" rows="2" required maxlength="1000"></textarea></label>
          <div>
            <button type="button" class="mini" aria-label="上移" :disabled="i === 1" @click="move(i,-1)"><ArrowUp /></button>
            <button type="button" class="mini" aria-label="下移" :disabled="i === model.contributors.length - 1" @click="move(i,1)"><ArrowDown /></button>
            <button type="button" class="mini danger" aria-label="移除条目" @click="model.contributors.splice(i,1)"><Trash2 /></button>
          </div>
        </template>
      </div>
      <footer>
        <button type="button" data-button-kind="soft" :disabled="model.contributors.length >= 200" @click="add"><Plus />添加贡献者</button>
        <button type="button" data-button-kind="entry" @click="preview = !preview">{{ preview ? '收起预览' : '预览效果' }}</button>
      </footer>
    </fieldset>
    <p v-if="error" role="alert">{{ error }}</p>
  </form>
  <section v-if="!editing || preview" class="thanks" :class="{ 'web-card': editing }">
    <h2>
      <button v-if="admin && !editing" type="button" @click="activate">鸣谢</button>
      <template v-else>鸣谢</template>
    </h2>
    <p>{{ model.intro }}</p>
    <div v-if="developer" class="contribution">
      <span>{{ developer }}</span><span>系统开发与维护</span>
    </div>
    <div v-for="(item, index) in model.contributors" :key="index" class="contribution">
      <span>{{ item.name }}</span><span>{{ item.contribution }}</span>
    </div>
  </section>
</template>
