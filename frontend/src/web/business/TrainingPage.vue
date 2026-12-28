<script setup lang="ts">
import { peopleApi } from "../api/people";
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, nextTick, ref, watch } from "vue";
import { ArrowLeft, CalendarDays, GraduationCap, Plus, Timer, Trash2, UsersRound } from "@lucide/vue";
import { validateTrainingSessionForm } from "../../features/training/trainingForms";
import type { TrainingParticipant } from "../../features/training/trainingTypes";
import { useWorkspace } from "../preview/workspace";
import { addParticipant, checkHours, defaultHours, eligible, trainingStatus, type Session } from "./records";
import { between, contains, dayKey, message, requireThat, sliced, totalHours, useGuard, usePage } from "../ui/work";
import Confirm from "../ui/Confirm.vue";
import Layer from "../ui/Layer.vue";
import MemberLookup from "../ui/MemberLookup.vue";
import Pager from "../ui/Pager.vue";
import RangeFields from "../ui/RangeFields.vue";

const w = useWorkspace();
const { data, devices } = w;
const api = w.server && peopleApi(w.server);
const canEdit = !w.readOnly || !!api;
const busy = ref(false);
function participantVersion(row: TrainingParticipant) {
  requireThat(row.webRevision, "请重新读取培训名单。");
  return { ...row, revision: row.webRevision };
}
const keyword = ref(""),
  participant = ref(""),
  status = ref("");
const today = dayKey();
const from = ref(today.slice(0, 4) + "-01-01");
const to = ref(new Date(Date.UTC(+today.slice(0, 4), +today.slice(5, 7), 0)).toISOString().slice(0, 10));
const linkedDate = data.sessions.find((s) => s.id === data.selectedCourse)?.trainingDate;
if (linkedDate && linkedDate < from.value) from.value = linkedDate;
if (linkedDate && linkedDate > to.value) to.value = linkedDate;
const page = usePage(keyword, status, from, to);
const id = ref(data.selectedCourse),
  mobileDetails = ref(!!data.selectedCourse);
data.selectedCourse = 0;
const list = computed(() =>
  data.sessions
    .filter(
      (s) =>
        s.status !== "ARCHIVED" &&
        (!status.value || status.value === s.status) &&
        between(s.trainingDate, from.value, to.value) &&
        contains(keyword.value, s.title, s.speaker, s.location),
    )
    .sort(
      (a, b) => b.trainingDate.localeCompare(a.trainingDate) || b.startTime.localeCompare(a.startTime) || b.id - a.id,
    ),
);
if (id.value) page.value = Math.max(1, 1 + Math.floor(list.value.findIndex((s) => s.id === id.value) / 8));
const visible = computed(() => sliced(list.value, page.value, 8));
const current = computed(() => visible.value.find((s) => s.id === id.value) ?? visible.value[0]);
const stations = computed(() =>
  devices.state.devices.filter((d) => d.trainingId === current.value?.id && d.mode === "TRAINING"),
);
const rows = computed(() =>
  (current.value?.roster ?? []).filter((p) => contains(participant.value, p.name, p.studentNo)),
);
const rosterPage = usePage(participant);
watch(
  () => current.value?.id,
  () => {
    participant.value = "";
    rosterPage.value = 1;
  },
);
const dialog = ref<"course" | "add" | "remove" | "duration" | "delete" | "status" | "remark">();
const draft = ref<Session>();
const edit = ref<TrainingParticipant>();
const hours = ref(0),
  memberId = ref(0),
  remark = ref(""),
  error = ref(""),
  original = ref("");
const edited = ref<TrainingParticipant>();
const inline = ref(0),
  inlineError = ref("");
const { leaving, guard, answer } = useGuard(() => !!edited.value);
defineExpose({ guard });
function stopInline() {
  edited.value = undefined;
  inlineError.value = "";
}
function startInline(row: TrainingParticipant) {
  edited.value = row;
  inline.value = row.durationHours;
  inlineError.value = "";
}
async function updateHours() {
  if (busy.value) return;
  if (!edited.value || !current.value) return;
  try {
    busy.value = true;
    w.manager();
    checkHours(inline.value);
    if (api) {
      const row = participantVersion(edited.value);
      await api.saveParticipant(
        row.sessionId,
        { studentNo: row.studentNo, name: row.name, remark: row.remark, durationHours: inline.value },
        row,
      );
      stopInline();
      w.notify("个人时长已更新");
      await w.refresh();
      return;
    }
    w.write();
    edited.value.durationHours = inline.value;
    current.value.revision++;
    w.saved(
      "培训记录",
      "调整个人时长",
      current.value.title + " · " + edited.value.name + " · " + inline.value + " 小时",
    );
    stopInline();
  } catch (e) {
    inlineError.value = message(e);
  } finally {
    busy.value = false;
  }
}
function snapshot() {
  return JSON.stringify([draft.value, memberId.value, hours.value, remark.value]);
}
function show(kind: NonNullable<typeof dialog.value>, row?: TrainingParticipant, create = false) {
  const s = current.value;
  draft.value = create
    ? {
        id: 0,
        title: "",
        trainingDate: dayKey(),
        startTime: "",
        endTime: "",
        speaker: "",
        location: "",
        description: "",
        status: "PLANNED",
        revision: 1,
        roster: [],
        durationHours: null,
      }
    : s && { ...s };
  edit.value = row;
  memberId.value = 0;
  hours.value = s && !create ? defaultHours(s) : 0;
  remark.value = row?.remark ?? "";
  error.value = "";
  original.value = snapshot();
  dialog.value = kind;
}
function close() {
  dialog.value = undefined;
  error.value = "";
}
function saveCourse(d: Session) {
  const err = Object.values(validateTrainingSessionForm(d))[0];
  requireThat(!err, err || "");
  if (d.id) {
    const previous = data.sessions.find((s) => s.id === d.id);
    requireThat(previous && previous.revision === d.revision, "场次已变更，请重新核对。");
    Object.assign(previous, d);
    w.syncSession(previous);
  } else {
    d.id = data.nextId++;
    data.sessions.unshift(d);
  }
  selectCourse(d);
}
function selectCourse(d: Session) {
  keyword.value = status.value = "";
  if (!between(d.trainingDate, from.value, to.value)) from.value = to.value = "";
  id.value = d.id;
  void nextTick(() => {
    page.value = Math.max(1, Math.floor(list.value.findIndex((item) => item.id === d.id) / 8) + 1);
  });
  mobileDetails.value = true;
}
async function submitLive(d: Session, action: NonNullable<typeof dialog.value>) {
  if (!api) return;
  const { id, webRevision: revision, durationRevision } = d;
  requireThat(!id || revision, "请刷新后核对场次。");
  if (action === "course" || action === "status") {
    const err = Object.values(validateTrainingSessionForm(d))[0];
    requireThat(!err, err || "");
    const { title, trainingDate, startTime, endTime, location, speaker, description, status } = d;
    const saved = await api.saveSession(
      { title, trainingDate, startTime, endTime, location, speaker, description, status },
      id ? { id, revision: revision! } : undefined,
    );
    d.id = saved.id;
  } else if (action === "delete") {
    requireThat(durationRevision !== undefined, "请刷新后核对参与名单。");
    await api.deleteSession(id, revision!, durationRevision);
    mobileDetails.value = false;
  } else {
    requireThat(eligible(d), "此场次已停止登记。");
    if (action === "duration") {
      checkHours(hours.value);
      requireThat(durationRevision !== undefined, "请刷新后核对名单。");
      await api.overwrite({ sessionId: id, revision: durationRevision, participants: d.roster.length }, hours.value);
    } else if (action === "add") {
      const person = data.members.find((m) => m.id === memberId.value);
      requireThat(person, "请选择已建档成员。");
      checkHours(hours.value);
      await api.saveParticipant(id, {
        name: person.name,
        studentNo: person.studentNo,
        durationHours: hours.value,
        remark: remark.value,
      });
      participant.value = "";
      rosterPage.value = 1;
    } else {
      requireThat(edit.value, "请选择参与者。");
      const row = participantVersion(edit.value);
      if (action === "remove") await api.removeParticipant(row);
      else
        await api.saveParticipant(
          id,
          { studentNo: row.studentNo, name: row.name, durationHours: row.durationHours, remark: remark.value },
          row,
        );
    }
  }
  await w.refresh();
  if (action === "course" || action === "status") selectCourse(d);
}
async function submit() {
  const d = draft.value;
  const s = current.value;
  if (!d || !dialog.value || busy.value) return;
  try {
    busy.value = true;
    if (!api) w.write();
    w.manager();
    if (dialog.value === "course" && s?.id === d.id && d.status === "CANCELED" && s.status !== "CANCELED") {
      dialog.value = "status";
      return;
    }
    const action = dialog.value;
    if (api) await submitLive(d, action);
    else if (action === "course" || action === "status") saveCourse(d);
    else {
      requireThat(s && s.id === d.id && s.revision === d.revision, "培训名单已发生变化，请重新核对。");
      if (action === "delete") {
        const index = data.sessions.indexOf(s);
        requireThat(index >= 0, "培训场次已不存在。");
        for (const device of stations.value) {
          device.mode = "UNASSIGNED";
          delete device.trainingId;
          delete device.trainingTitle;
          device.revision++;
        }
        // The session owns its roster. Personal records and statistics derive from data.sessions.
        data.sessions.splice(index, 1);
        id.value = 0;
        mobileDetails.value = false;
      } else {
        requireThat(eligible(s), "此场次已停止登记。");
        if (action === "add") {
          const person = data.members.find((m) => m.id === memberId.value);
          requireThat(person, "请先选择已建档成员。");
          addParticipant(s, person, hours.value, remark.value);
          participant.value = "";
          rosterPage.value = 1;
        } else if (action === "duration") {
          checkHours(hours.value);
          s.durationHours = hours.value;
          s.roster.forEach((item) => (item.durationHours = hours.value));
          w.syncSession(s);
        } else if (edit.value) {
          if (action === "remove") s.roster.splice(s.roster.indexOf(edit.value), 1);
          else edit.value.remark = remark.value;
          s.revision++;
        }
      }
    }
    const labels = {
      course: "保存场次",
      status: "取消培训",
      add: "补录成员",
      remark: "修改备注",
      remove: "移除参与者",
      delete: "删除培训",
      duration: "覆盖全场时长",
    };
    w.saved("培训记录", labels[action], d.title + (action === "duration" ? " · " + hours.value + " 小时" : ""));
    close();
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="work courses" :class="{ 'details-open': mobileDetails }">
    <section class="web-card stack training-tools" :inert="!!edited">
      <div class="bar">
        <h2>
          <GraduationCap />培训场次 <small>{{ list.length }} 场</small>
        </h2>
        <PageAction v-if="canEdit">
          <button :disabled="!!edited" data-button-kind="action" @click="show('course', undefined, true)">
            <Plus />
            新建培训
          </button>
        </PageAction>
      </div>
      <div class="tools">
        <input type="search" v-model.trim="keyword" aria-label="搜索培训" placeholder="搜索培训、主讲人或地点" />
        <select v-model="status" aria-label="场次状态">
          <option value="">全部状态</option>
          <option value="PLANNED">计划中</option>
          <option value="COMPLETED">已完成</option>
          <option value="CANCELED">已取消</option>
        </select>
        <RangeFields v-model:from="from" v-model:to="to" />
      </div>
    </section>
    <div v-if="current" class="course-grid">
      <aside class="stack course-index" :inert="!!edited">
        <button
          v-for="s in visible"
          :key="s.id"
          class="web-card course-link"
          :aria-pressed="current.id === s.id"
          @click="
            id = s.id;
            mobileDetails = true;
          "
        >
          <strong>{{ s.title }}</strong>
          <small>{{ s.trainingDate }} · {{ s.roster.length }} 人</small>
          <span class="badge" :class="{ good: s.status === 'COMPLETED', off: !eligible(s) }">
            {{ trainingStatus[s.status] }}
          </span>
        </button>
        <Pager v-model="page" :total="list.length" :size="8" />
      </aside>
      <div class="stack course-details">
        <button class="link mobile-back" :disabled="!!edited" @click="mobileDetails = false">
          <ArrowLeft />
          返回场次列表
        </button>
        <section class="web-card stack" :inert="!!edited">
          <div class="bar">
            <h2>
              <GraduationCap />
              {{ current.title }}
            </h2>
            <div v-if="canEdit" class="actions">
              <IconAction label="编辑培训" @click="show('course')" />
              <IconAction class="danger" label="删除培训" @click="show('delete')" />
            </div>
          </div>
          <p class="inline">
            <CalendarDays />
            {{ current.trainingDate }}　{{ current.startTime }} {{ current.endTime ? "– " + current.endTime : "" }}　{{
              current.speaker || "主讲人待定"
            }}
            ·
            {{ current.location || "地点待定" }}
          </p>
          <p v-if="current.description">{{ current.description }}</p>
          <div class="metrics">
            <div class="metric-item">
              <Timer />
              统一时长
              <strong>{{ defaultHours(current) }} 小时</strong>
            </div>
            <div class="metric-item">
              <UsersRound />
              已登记
              <strong>{{ current.roster.length }} 人</strong>
            </div>
            <div class="metric-item">
              累计时长
              <strong>{{ totalHours(current.roster) }} 小时</strong>
            </div>
          </div>
          <div class="bar">
            <small>
              关联签到台 ·
              {{
                stations
                  .map((d) => d.name + (d.paused || d.state !== "ACTIVE" || !eligible(current!) ? "（暂停）" : ""))
                  .join("、") || "未绑定"
              }}
            </small>
            <button
              v-if="canEdit && eligible(current)"
              type="button"
              class="duration-action"
              data-button-kind="entry"
              @click="show('duration')"
            >
              <Timer aria-hidden="true" />修改统一时长
            </button>
          </div>
        </section>
        <section class="web-card stack">
          <header class="bar" :inert="!!edited">
            <h2>参与名单</h2>
            <div class="tools roster-tools">
              <input v-model.trim="participant" type="search" placeholder="搜索姓名或学号" aria-label="搜索名单" />
              <button v-if="canEdit && eligible(current)" data-button-kind="soft" @click="show('add')">
                <Plus />
                补录成员
              </button>
            </div>
          </header>
          <p v-if="inlineError" role="alert">{{ inlineError }}</p>
          <div class="grid-scroll" v-if="rows.length">
            <table>
              <thead>
                <tr>
                  <th>姓名 / 学号</th>
                  <th>计入时长</th>
                  <th>备注</th>
                  <th v-if="canEdit && eligible(current)">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in sliced(rows, rosterPage, 20)" :key="row.id">
                  <td>
                    <strong>{{ row.name }}</strong>
                    <small>{{ row.studentNo }}</small>
                  </td>
                  <td>
                    <form class="inline" v-if="edited === row" @submit.prevent="updateHours">
                      <input
                        type="number"
                        v-model.number="inline"
                        min="0"
                        step=".01"
                        max="999.99"
                        aria-label="个人时长"
                        required
                        @keydown.esc="stopInline"
                      />
                      <button class="link">保存</button>
                      <button class="link" type="button" @click="stopInline">取消</button>
                    </form>
                    <button
                      v-else-if="canEdit && eligible(current)"
                      class="link"
                      :disabled="!!edited"
                      @click="startInline(row)"
                    >
                      {{ row.durationHours }} 小时
                    </button>
                    <span v-else>{{ row.durationHours }} 小时</span>
                  </td>
                  <td class="wrap">{{ row.remark || "—" }}</td>
                  <td v-if="canEdit && eligible(current)">
                    <div class="actions">
                      <IconAction label="备注" :disabled="!!edited" @click="show('remark', row)" />
                      <button
                        class="icon-btn danger"
                        :disabled="!!edited"
                        :aria-label="'移除' + row.name"
                        @click="show('remove', row)"
                      >
                        <Trash2 />
                      </button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="blank">{{ participant ? "没有匹配的成员" : "还没有参与记录" }}</p>
          <div :inert="!!edited"><Pager v-model="rosterPage" :total="rows.length" :size="20" /></div>
        </section>
      </div>
    </div>
    <section v-else class="web-card blank">当前范围内没有培训场次</section>
    <Layer
      v-if="(dialog === 'course' || dialog === 'add' || dialog === 'remark' || dialog === 'duration') && draft"
      v-slot="{ cancel }"
      :drawer="dialog === 'course'"
      :dirty="snapshot() !== original"
      :title="
        dialog === 'course'
          ? draft.id
            ? '编辑培训'
            : '新建培训'
          : dialog === 'add'
            ? '补录成员'
            : dialog === 'remark'
              ? '修改备注'
              : '修改统一时长'
      "
      @close="close"
    >
      <form @submit.prevent="submit">
        <template v-if="dialog === 'course'">
          <label>
            培训标题
            <input required maxlength="100" v-model.trim="draft.title" />
          </label>
          <div class="fields">
            <label>
              培训日期
              <input required type="date" v-model="draft.trainingDate" />
            </label>
            <label>
              状态
              <select v-model="draft.status">
                <option value="PLANNED">计划中</option>
                <option value="COMPLETED">已完成</option>
                <option value="CANCELED">已取消</option>
              </select>
            </label>
            <label>
              开始时间
              <input type="time" v-model="draft.startTime" />
            </label>
            <label>
              结束时间
              <input type="time" v-model="draft.endTime" />
            </label>
          </div>
          <label>
            主讲人
            <input maxlength="120" v-model.trim="draft.speaker" />
          </label>
          <label>
            地点
            <input maxlength="120" v-model.trim="draft.location" />
          </label>
          <label>
            培训说明
            <textarea maxlength="1000" v-model.trim="draft.description"></textarea>
          </label>
          <p class="note">未设置统一时长时，按起止时间计算。调整时间不会覆盖已登记的个人时长。</p>
        </template>
        <MemberLookup v-if="dialog === 'add'" v-model="memberId" />
        <label v-if="dialog === 'add' || dialog === 'duration'">
          时长（小时）
          <input type="number" v-model.number="hours" min="0" max="999.99" step=".01" required />
        </label>
        <label v-if="dialog === 'add' || dialog === 'remark'">
          备注
          <textarea maxlength="500" v-model.trim="remark"></textarea>
        </label>
        <p v-if="dialog === 'duration'" class="note warning">
          将覆盖本场 {{ draft.roster.length }} 人的全部时长，包括已单独调整及零时长的记录。之后新登记也使用该值。
        </p>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="cancel">取消</button>
          <button data-button-kind="action" :class="{ danger: dialog === 'duration' }">
            {{ dialog === "duration" ? "确认覆盖" : "保存" }}
          </button>
        </footer>
      </form>
    </Layer>
    <Confirm
      v-if="dialog === 'delete' || dialog === 'remove' || dialog === 'status'"
      :title="dialog === 'delete' ? '删除培训？' : dialog === 'status' ? '取消培训？' : '移除参与记录？'"
      danger
      :error="error"
      @close="dialog === 'status' ? (dialog = 'course') : close()"
      @confirm="submit"
    >
      <p v-if="dialog === 'remove'">确认移除 {{ edit?.name }} 的本场记录？相关统计会同步更新。</p>
      <p v-else-if="dialog === 'delete' && current">
        将永久删除「{{ current.title }}」及 {{ current.roster.length }} 条参与记录， 同步扣除本场累计
        {{ totalHours(current.roster) }} 小时。此操作无法撤销。
        <template v-if="stations.length">{{ stations.length }} 台关联签到台将变为待配置。</template>
      </p>
      <p v-else>「{{ draft?.title }}」将停止现场登记，关联签到台需要另选场次。已有名单保留。</p>
    </Confirm>
    <Confirm
      v-if="leaving"
      title="放弃未保存的时长？"
      danger
      action="放弃修改"
      @close="answer(false)"
      @confirm="answer(true)"
    />
  </div>
</template>

<style scoped>
.courses button.duration-action {
  padding-inline: 14px;
  --ui-button-color: var(--ui-button-accent);
  --ui-button-border: color-mix(in srgb, var(--ui-button-accent) 42%, white);
}
.bar .roster-tools {
  flex: 1 1 340px;
  justify-content: end;
}
.course-grid {
  display: grid;
  grid-template-columns: clamp(200px, 20vw, 260px) minmax(0, 1fr);
  gap: 18px;
}
.courses .course-index {
  align-self: start;
  background: white;
  box-shadow: var(--shadow);
  border-radius: var(--web-card);
  padding: 8px;
  gap: 3px;
}
.courses .course-index .course-link {
  border-radius: var(--web-inner);
  box-shadow: none;
}
.courses .course-link {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  text-align: left;
  justify-items: start;
  gap: 7px;
  padding: 13px 14px;
  background: white;
}
.courses .course-link strong {
  font-size: 16px;
}
.courses .course-index .course-link[aria-pressed="true"] {
  background: var(--web-group);
  box-shadow: inset 0 0 0 1.5px var(--theme-accent);
  color: var(--theme-hover);
}
.courses .course-index .course-link:hover {
  box-shadow: inset 0 0 0 1px var(--theme-accent);
}
.courses .inline input {
  width: 100px;
}
.courses td .inline {
  flex-wrap: nowrap;
}
.courses .mobile-back {
  display: none;
}
@media (max-width: 820px) {
  .course-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .courses:not(.details-open) .course-details,
  .details-open .course-index,
  .details-open .training-tools {
    display: none;
  }
  .courses .mobile-back {
    display: flex;
    justify-self: start;
  }
  .courses .segment button {
    padding-inline: 10px;
  }
}
</style>
