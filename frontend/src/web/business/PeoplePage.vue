<script setup lang="ts">
import { operationsApi } from "../api/operations";
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, ref, watch } from "vue";
import {
  BadgeCheck,
  ContactRound,
  KeyRound,
  Plus,
  Search,
  Trash2,
  Unlock,
  UserCheck,
  UsersRound,
  UserX,
} from "@lucide/vue";
import { roleLabel } from "../../app/adminNavigation";
import { memberAssessments, memberAssessmentStatus } from "../../features/members/memberDirectory";
import { useWorkspace } from "../preview/workspace";
import { peopleApi } from "../api/people";
import { accountApi } from "../api/access";
import { requireThat, contains, message, sliced, usePage } from "../ui/work";
import { type Person, skillEligible } from "./records";
import { peopleCommands } from "./people";
import Layer from "../ui/Layer.vue";
import Pager from "../ui/Pager.vue";
import Confirm from "../ui/Confirm.vue";

const w = useWorkspace();
const { data, who, role } = w;
const skills = role() === "MINISTER";
const ops = peopleCommands(w);
const api = w.server ? peopleApi(w.server) : undefined;
const readOnly = w.readOnly && !api;
const password = ref(""),
  temporary = ref(""),
  busy = ref(false);
const today = ref<Awaited<ReturnType<ReturnType<typeof peopleApi>["today"]>>>();
async function reloadToday() {
  if (!skills || !api) return;
  try {
    today.value = await api.today();
  } catch (e) {
    w.notify(message(e));
  }
}
void reloadToday();
if (w.server && role() === "ADMIN") {
  const operations = operationsApi(w.server);
  watch(
    () => data.members,
    async (members) => {
      try {
        const locks = new Set((await operations.locks()).map((lock) => lock.userId));
        for (const member of members) member.locked = locks.has(member.id);
      } catch (e) {
        w.notify(message(e));
      }
    },
    { immediate: true },
  );
}
const roles = (["MEMBER", "MINISTER", "PRESIDENT", "ADMIN"] as const).filter(
  (r) => role() === "ADMIN" || r !== "ADMIN",
);
const keyword = ref(""),
  group = ref(""),
  status = ref(""),
  grade = ref(""),
  assessment = ref("");
const filters = [keyword, group, status, grade, assessment];
const page = usePage(...filters);
const selected = ref<number[]>([]);
watch(filters, () => (selected.value = []));
const people = computed(() =>
  skills && api
    ? (today.value?.items ?? []).map(
        (item): Person => ({
          ...item,
          role: "MEMBER",
          status: "ACTIVE",
          revision: 0,
          grade: data.recordPeople.find((p) => p.id === item.id)?.grade,
        }),
      )
    : data.members.filter((person) => (skills ? skillEligible(person, data.duties) : ops.editable(person))),
);
const grades = computed(() => [...new Set(people.value.map((p) => p.grade).filter(Boolean))].sort().reverse());
const filtered = computed(() =>
  people.value.filter(
    (p) =>
      contains(keyword.value, p.name, p.studentNo, skills ? undefined : p.major) &&
      (!group.value || group.value === p.role) &&
      (!status.value || status.value === p.status) &&
      (!grade.value || grade.value === p.grade) &&
      (!assessment.value ||
        memberAssessments.some((a) => a.key === assessment.value && memberAssessmentStatus(p, a.key) !== "PASSED")),
  ),
);
const selectable = computed(() => filtered.value.filter((p) => p.id !== who().id).map((p) => p.id));
const all = computed(() => !!selectable.value.length && selectable.value.every((id) => selected.value.includes(id)));
const draft = ref<Person>();
const initial = ref("");
const reason = ref(""),
  error = ref("");
const dirty = computed(() => !!draft.value && (JSON.stringify(draft.value) !== initial.value || !!reason.value));
type Op = "启用账号" | "停用账号" | "删除成员" | "重置密码" | "解除锁定" | "保存成员";
const op = ref<Op>(),
  manual = ref(false);
function open(person?: Person) {
  draft.value = person
    ? { ...person }
    : {
        id: 0,
        studentNo: "",
        name: "",
        role: "MEMBER",
        status: "ACTIVE",
        grade: "",
        major: "",
        phone: "",
        qq: "",
        disassemblyAssessment: "NOT_PASSED",
        osReinstallAssessment: "NOT_PASSED",
        revision: 0,
      };
  initial.value = JSON.stringify(draft.value);
  error.value = reason.value = "";
}
function close() {
  password.value = temporary.value = "";
  draft.value = undefined;
  op.value = undefined;
  reason.value = error.value = "";
}
function ask(action: Op) {
  error.value = "";
  password.value = temporary.value = "";
  manual.value = false;
  op.value = action;
}
function submit() {
  if (api) return execute();
  if (op.value === "删除成员" || op.value === "重置密码") return w.verify(op.value, execute);
  execute();
}
async function submitLive(person?: Person) {
  if (!api || !w.server) return;
  const action = op.value;
  if (action === "启用账号" || action === "停用账号") {
    requireThat(selected.value.length, "请选择成员。");
    const result = await api.bulk([...selected.value], action === "启用账号" ? "ACTIVE" : "DISABLED", reason.value);
    w.notify("已更新 " + result.updated + " 人，跳过 " + result.skipped + " 人");
    return;
  }
  requireThat(person, "请选择成员。");
  if (skills) {
    const row = today.value?.items.find((m) => m.id === person.id);
    requireThat(row && today.value, "考核名单已变化。");
    await api.mark(today.value.date, row, {
      disassemblyAssessment: person.disassemblyAssessment!,
      osReinstallAssessment: person.osReinstallAssessment!,
    });
    await reloadToday();
  } else if (action === "删除成员" || action === "重置密码" || action === "解除锁定") {
    if (action !== "解除锁定") requireThat(reason.value.trim(), "请填写操作原因。");
    if (action === "重置密码" && manual.value) requireThat(temporary.value, "请填写临时密码。");
    requireThat(password.value, "请输入当前管理员密码。");
    await accountApi(w.server).verify(password.value);
    if (action === "删除成员") await api.remove(person.id, reason.value);
    else if (action === "重置密码")
      await api.reset(person.id, reason.value, manual.value ? temporary.value : undefined);
    else await api.unlock(person.id);
  } else {
    const {
      studentNo,
      name,
      role,
      status,
      phone,
      major,
      grade,
      qq,
      webRevision,
      disassemblyAssessment,
      osReinstallAssessment,
    } = person;
    const fields = { name, role, phone, major, grade, qq };
    if (person.id) {
      requireThat(webRevision, "请刷新成员名册后重试。");
      await api.edit(
        { ...person, revision: webRevision },
        {
          ...fields,
          status,
          reason: reason.value,
          ...(role === "MEMBER" ? { disassemblyAssessment, osReinstallAssessment } : {}),
        },
      );
    } else await api.create({ ...fields, studentNo });
  }
  w.notify((action || "保存") + "成功");
}
async function execute() {
  if (busy.value) return;
  const person = draft.value;
  if (person?.id && !skills && !op.value) {
    const original = data.members.find((m) => m.id === person.id);
    if (original?.role !== person.role || original?.status !== person.status) return ask("保存成员");
  }
  try {
    busy.value = true;
    if (api) {
      await submitLive(person);
      await w.refresh();
    } else if (op.value === "启用账号" || op.value === "停用账号")
      ops.bulk(selected.value, op.value === "启用账号", reason.value);
    else if (person) {
      if (skills) ops.skills(person);
      else if (op.value && op.value !== "保存成员") ops.sensitive(person, op.value, reason.value, manual.value);
      else ops.save(person, reason.value);
    }
    selected.value = [];
    close();
  } catch (e) {
    error.value = message(e);
  } finally {
    password.value = "";
    busy.value = false;
  }
}
</script>
<template>
  <div class="work">
    <section class="web-card stack">
      <header class="bar directory-tools">
        <div v-if="!skills && selected.length" class="selection">
          <strong aria-live="polite">已选 {{ selected.length }} 人</strong>
          <button type="button" data-button-kind="entry" aria-label="批量启用" @click="ask('启用账号')">
            <UserCheck aria-hidden="true" />启用
          </button>
          <button
            type="button"
            data-button-kind="entry"
            class="destructive"
            aria-label="批量停用"
            @click="ask('停用账号')"
          >
            <UserX aria-hidden="true" />停用
          </button>
          <IconAction label="取消选择" @click="selected = []" />
        </div>
        <h2 v-else>
          <BadgeCheck v-if="skills" />
          <UsersRound v-else />
          {{ skills ? "今日可考核成员" : "协会成员" }}
          <span class="badge">{{ filtered.length }} 人</span>
        </h2>
        <PageAction>
          <button v-if="!skills && !readOnly" data-button-kind="action" @click="open()">
            <Plus />
            新增成员
          </button>
        </PageAction>
      </header>
      <p v-if="skills">仅显示今天通过签到台签到、签到未被驳回的启用普通成员。</p>
      <div class="tools">
        <input v-model.trim="keyword" type="search" placeholder="搜索姓名或学号" aria-label="搜索成员" />
        <select v-if="!skills" v-model="group" aria-label="角色">
          <option value="">全部角色</option>
          <option v-for="r in roles" :key="r" :value="r">{{ roleLabel(r) }}</option>
        </select>
        <select v-model="grade" aria-label="年级">
          <option value="">全部年级</option>
          <option v-for="g in grades" :key="g" :value="g">{{ g }}</option>
        </select>
        <select v-if="!skills" v-model="status" aria-label="账号状态">
          <option value="">全部状态</option>
          <option value="ACTIVE">启用</option>
          <option value="DISABLED">停用</option>
        </select>
        <select v-model="assessment" aria-label="考核筛选">
          <option value="">全部考核</option>
          <option v-for="a in memberAssessments" :key="a.key" :value="a.key">{{ a.shortLabel }}未通过</option>
        </select>
        <IconAction label="重置" @click="filters.forEach((item) => (item.value = ''))" />
      </div>
      <div v-if="filtered.length" class="grid-scroll people-list record-list">
        <table>
          <thead>
            <tr>
              <th v-if="!skills && !readOnly" class="select-all">
                <input
                  type="checkbox"
                  :checked="all"
                  aria-label="全选筛选结果"
                  @change="selected = all ? [] : [...selectable]"
                />
                <span>全选筛选结果</span>
              </th>
              <th>姓名 / 学号</th>
              <th>年级</th>
              <th v-if="!skills">角色</th>
              <th v-for="a in memberAssessments" :key="a.key">{{ a.shortLabel }}</th>
              <th v-if="!skills">状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="person in sliced(filtered, page)" :key="person.id">
              <td v-if="!skills && !readOnly" class="select-member">
                <input
                  v-model="selected"
                  :disabled="person.id === who().id"
                  type="checkbox"
                  :value="person.id"
                  :aria-label="'选择' + person.name"
                />
              </td>
              <td class="primary-cell">
                <button class="contact" @click="open(person)">
                  <span aria-hidden="true">{{ person.name.slice(0, 1) }}</span>
                  <strong>{{ person.name }}</strong>
                  <small>{{ person.studentNo }}</small>
                </button>
              </td>
              <td>{{ person.grade || "—" }}</td>
              <td v-if="!skills">{{ roleLabel(person.role) }}</td>
              <td v-for="a in memberAssessments" :key="a.key" :data-field="a.shortLabel">
                <span v-if="memberAssessmentStatus(person, a.key) === 'PASSED'" class="badge good">已通过</span>
                <span v-else class="badge off">未通过</span>
              </td>
              <td v-if="!skills">
                <span class="badge" :class="{ off: person.status === 'DISABLED' }">
                  {{ person.status === "ACTIVE" ? "启用" : "停用" }}
                </span>
                <small v-if="role() === 'ADMIN' && person.locked">已锁定</small>
              </td>
              <td class="row-action">
                <IconAction :label="readOnly ? '详情' : skills ? '登记考核' : '管理'" @click="open(person)" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="blank">
        <Search />
        没有符合条件的成员
      </p>
      <Pager v-model="page" :total="filtered.length" :size="10" />
    </section>
    <Layer
      v-if="draft"
      v-slot="{ cancel }"
      :title="readOnly ? '成员详情' : skills ? '登记技能考核' : draft.id ? '管理成员' : '新增成员'"
      :dirty="dirty"
      drawer
      @close="close"
    >
      <form @submit.prevent="submit">
        <fieldset :disabled="readOnly" style="display: contents">
          <h3 v-if="skills">{{ draft.name }} · {{ draft.studentNo }}</h3>
          <template v-else>
            <div class="fields">
              <label>
                学号
                <input
                  v-model.trim="draft.studentNo"
                  required
                  maxlength="32"
                  inputmode="numeric"
                  :readonly="!!draft.id"
                />
              </label>
              <label>
                姓名
                <input v-model.trim="draft.name" required maxlength="64" />
              </label>
              <label>
                角色
                <select v-model="draft.role" :disabled="draft.id === who().id">
                  <option v-for="r in roles" :key="r" :value="r">{{ roleLabel(r) }}</option>
                </select>
              </label>
              <label v-if="draft.id">
                账号状态
                <select v-model="draft.status" :disabled="draft.id === who().id">
                  <option value="ACTIVE">启用</option>
                  <option value="DISABLED">停用</option>
                </select>
              </label>
              <label>
                年级
                <input v-model.trim="draft.grade" placeholder="例如 2025级" />
              </label>
              <label>
                学院
                <input v-model.trim="draft.major" maxlength="128" />
              </label>
              <label>
                手机号
                <input v-model.trim="draft.phone" inputmode="tel" maxlength="11" />
              </label>
              <label>
                QQ
                <input v-model.trim="draft.qq" inputmode="numeric" maxlength="20" />
              </label>
            </div>
            <p v-if="!draft.id" class="note">
              初始密码由姓名拼音首字母和学号后六位组成，首次登录需修改。<template v-if="!api">预览只使用示例资料。</template>
            </p>
          </template>
          <div v-if="draft.id && draft.role === 'MEMBER'" class="fields">
            <label v-for="a in memberAssessments" :key="a.key">
              {{ a.label }}
              <select v-model="draft[a.key]">
                <option value="NOT_PASSED">未通过</option>
                <option value="PASSED">已通过</option>
              </select>
            </label>
          </div>
          <label v-if="draft.id && !skills && !readOnly">
            操作原因
            <input v-model.trim="reason" maxlength="500" placeholder="可选，删除时必填" />
          </label>
          <p v-if="error && !op" role="alert">{{ error }}</p>
        </fieldset>
        <footer v-if="!readOnly">
          <button data-button-kind="entry" type="button" @click="cancel">取消</button>
          <button data-button-kind="action" :disabled="busy || !dirty">保存修改</button>
        </footer>
      </form>
      <template v-if="!readOnly && draft.id && role() === 'ADMIN' && JSON.stringify(draft) === initial">
        <h2>
          <ContactRound />
          账号操作
        </h2>
        <p v-if="draft.mustChangePassword">下次登录需修改密码。</p>
        <div class="actions account-actions">
          <button type="button" data-button-kind="entry" @click="ask('重置密码')">
            <KeyRound aria-hidden="true" />重置密码
          </button>
          <button v-if="draft.locked" type="button" data-button-kind="entry" @click="ask('解除锁定')">
            <Unlock aria-hidden="true" />解除锁定
          </button>
          <button
            v-if="draft.id !== who().id"
            type="button"
            data-button-kind="entry"
            class="destructive"
            @click="ask('删除成员')"
          >
            <Trash2 aria-hidden="true" />删除成员
          </button>
        </div>
      </template>
    </Layer>
    <Confirm
      :disabled="busy"
      v-if="op"
      :title="'确认' + op + '？'"
      :action="'确认' + op"
      :danger="op !== '启用账号' && op !== '保存成员'"
      :error="error"
      @confirm="submit"
      @close="
        op = undefined;
        error = '';
      "
    >
      <p v-if="op === '删除成员'">删除 {{ draft?.name }} 后无法撤销。已有历史记录的成员只能停用。</p>
      <template v-else-if="op === '重置密码'">
        <p>{{ draft?.name }} 的所有会话将失效，下次登录必须改密。{{ api ? "" : "预览不接收或生成密码。" }}</p>
        <label>
          重置方式
          <select v-model="manual">
            <option :value="false">恢复初始密码规则</option>
            <option :value="true">管理员另设临时密码{{ api ? "" : "（模拟）" }}</option>
          </select>
        </label>
      </template>
      <p v-else-if="op === '解除锁定'">允许 {{ draft?.name }} 重新尝试登录。</p>
      <p v-else-if="op === '保存成员'">角色或启用状态将发生变化，原会话将失效。</p>
      <p v-else>即将对选中的 {{ selected.length }} 人执行此操作，包含其他分页中已选中的成员。</p>
      <label v-if="api && op === '重置密码' && manual"
        >临时密码<input type="password" v-model="temporary" maxlength="64" autocomplete="new-password"
      /></label>
      <label v-if="api && (op === '删除成员' || op === '重置密码' || op === '解除锁定')"
        >管理员密码<input type="password" v-model="password" maxlength="128" autocomplete="current-password"
      /></label>
      <label v-if="op !== '保存成员'">
        操作原因
        <input v-model.trim="reason" maxlength="500" />
      </label>
    </Confirm>
  </div>
</template>
<style scoped>
.directory-tools {
  min-height: 44px;
}
.directory-tools h2,
.selection {
  min-height: 44px;
}
.selection {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}
.selection strong {
  margin-right: 4px;
}
:is(.selection, .account-actions) button[data-button-kind="entry"] {
  padding-inline: 14px;
  --ui-button-color: var(--ui-button-accent);
  --ui-button-border: color-mix(in srgb, var(--ui-button-accent) 42%, white);
}
:is(.selection, .account-actions) .destructive {
  --ui-button-accent: var(--ui-danger);
}
@container workspace (max-width: 520px) {
  .selection {
    gap: 5px;
  }
  .selection strong {
    margin-right: 0;
    font-size: 13px;
  }
  .selection button[data-button-kind="entry"] {
    padding-inline: 9px;
  }
  .selection button[data-button-kind="entry"] svg {
    display: none;
  }
}
@media (max-width: 540px) {
  .account-actions button[data-button-kind="entry"] {
    flex: 1;
    padding-inline: 10px;
  }
}
@container workspace (max-width: 380px) {
  .work .directory-tools {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    justify-items: start;
  }
}
.select-all span {
  display: none;
}
@container workspace (max-width: 740px) {
  .record-list:has(.select-all) thead {
    display: block;
    position: static;
    width: auto;
    height: auto;
    clip-path: none;
  }
  .record-list thead tr,
  .record-list .select-all {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .record-list .select-all {
    width: 100%;
    min-height: 44px;
  }
  .record-list th:not(.select-all) {
    display: none;
  }
  .select-all span {
    display: inline;
  }
  .record-list .select-member {
    order: -3;
  }
  .people-list tr:has(input:checked) {
    background: var(--web-group);
  }
  .people-list .contact span {
    display: none;
  }
  .people-list .contact strong,
  .people-list .contact small {
    grid-column: 1 / -1;
  }
}
.people-list .contact {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0 10px;
  text-align: left;
  min-height: 44px;
}
.contact span {
  grid-row: span 2;
  display: grid;
  place-items: center;
  background: var(--theme-tint);
  color: var(--theme-hover);
  width: 36px;
  height: 36px;
  border-radius: 50%;
}
.contact:hover strong {
  color: var(--theme-accent);
}
.people-list tr:has(input:checked) td {
  background: var(--web-group);
}
</style>
