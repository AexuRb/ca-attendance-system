<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import PageAction from "../ui/PageAction.vue";
import { computed, ref } from "vue";
import { ListChecks, Clock3, Plus } from "@lucide/vue";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import { dutyApi } from "../api/duty";
import { requireThat, between, contains, message, sliced, usePage, stamp } from "../ui/work";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
import Confirm from "../ui/Confirm.vue";
import MemberLookup from "../ui/MemberLookup.vue";
import Pager from "../ui/Pager.vue";
import RangeFields from "../ui/RangeFields.vue";
import {
  submittedTime,
  permitted,
  pending,
  start,
  end,
  result,
  statuses,
  keys,
  parts,
  reviewed,
  review,
  changeDuty,
  type Change,
  type Part,
} from "./duty";
import type { Duty } from "./records";
const props = defineProps<{ source: PreviewKiosks; queue?: boolean; mine?: boolean }>();
const w = props.source.workspace;
const api = w.server ? dutyApi(w.server) : undefined;
const busy = ref(false);
const readOnly = w.readOnly && !api;
const full = !readOnly && !props.mine && w.role() !== "MINISTER";
const search = ref(""),
  from = ref(""),
  to = ref(""),
  state = ref("");
const page = usePage(search, from, to, state);
const list = computed(() =>
  w.data.duties
    .filter((r) => {
      if (props.queue) return pending(w, r);
      return (
        (props.mine ? r.userId === w.who().id : w.role() !== "MEMBER") &&
        between(r.dutyDate, from.value, to.value) &&
        contains(search.value, r.name, r.studentNo) &&
        (!state.value || result(r).state === state.value)
      );
    })
    .sort((a, b) => start(b).localeCompare(start(a))),
);
const visible = computed(() => sliced(list.value, page.value));
const detail = ref<Duty>(),
  draft = ref<Change>(),
  base = ref(""),
  error = ref(""),
  confirm = ref(""),
  reason = ref("");
const choice = ref<{ rows: Duty[]; key: Part | "ALL"; reject: boolean; revision?: string }>();
function ask(rows: Duty[], key: Part | "ALL", reject = false) {
  error.value = reason.value = "";
  choice.value = {
    rows: rows.map((r) => ({ ...r })),
    key,
    reject,
    revision: rows.length === w.data.queueCount ? w.data.queueRevision : undefined,
  };
}
function edit(r?: Duty, remove = false) {
  draft.value = {
    id: r?.id ?? 0,
    revision: r?.revision ?? 0,
    userId: r?.userId ?? 0,
    from: r ? start(r) : stamp().replace(" ", "T"),
    to: r ? end(r) : "",
    reason: "",
    recompute: false,
    input: r?.checkInStatus ?? "APPROVED",
    output: r?.checkOutTime ? r.checkOutStatus : "APPROVED",
  };
  base.value = JSON.stringify(draft.value);
  detail.value = r;
  error.value = "";
  confirm.value = remove ? "删除" : "";
}
function versioned(row: Duty) {
  requireThat(row.webRevision, "记录已变化，请刷新后重试。");
  return { id: row.id, revision: row.webRevision };
}
async function submit() {
  if (busy.value) return;
  busy.value = true;
  try {
    if (choice.value) {
      const { rows, key, reject } = choice.value;
      if (api) {
        if (key === "ALL") {
          const revision = choice.value.revision;
          requireThat(revision, "待审核队列已变化，请刷新后重新确认。");
          await api.approve([], "ALL", revision);
        } else {
          requireThat(!reject || reason.value.trim(), "驳回时请填写原因。");
          await api.review(
            versioned(rows[0]!),
            key === "checkInStatus" ? "CHECK_IN" : "CHECK_OUT",
            reject ? "REJECT" : "APPROVE",
            reason.value,
          );
        }
      } else review(w, rows, key, reject, reason.value);
    } else if (api && draft.value) {
      const d = draft.value;
      requireThat(d.reason.trim(), "请填写操作原因。");
      const original = d.id ? detail.value : undefined;
      const body = {
        checkInTime: submittedTime(d.from, original?.exactIn),
        checkOutTime: d.to ? submittedTime(d.to, original?.exactOut) : null,
        reason: d.reason,
      };
      if (d.id) {
        const row = versioned(detail.value!);
        if (confirm.value === "删除") await api.remove(row, d.reason);
        else
          await api.edit(row, {
            ...body,
            checkInStatus: d.input,
            checkOutStatus: d.to ? d.output : "NOT_SUBMITTED",
            recomputeSnapshot: d.recompute,
          });
      } else {
        const person = w.data.members.find((m) => m.id === d.userId);
        requireThat(person, "请选择成员。");
        await api.create({ ...body, studentNo: person.studentNo });
      }
    } else if (draft.value) changeDuty(props.source, draft.value, confirm.value === "删除");
    if (api) {
      w.notify("值班记录已更新");
      await w.refresh();
    }
    choice.value = draft.value = detail.value = undefined;
    confirm.value = "";
  } catch (e) {
    error.value = message(e);
    if (confirm.value === "覆盖") confirm.value = "";
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="work">
    <section class="web-card stack duty-list">
      <header class="bar">
        <h2>
          <ListChecks v-if="queue" />
          <Clock3 v-else />
          {{ queue ? "待审核记录" : mine ? "值班明细" : "签到与签退" }}
          <small>{{ list.length }} 条</small>
        </h2>
        <PageAction>
          <button v-if="queue && !readOnly" data-button-kind="entry" :disabled="!list.length" @click="ask(list, 'ALL')">
            <ListChecks />
            全部通过
          </button>
          <button v-else-if="full" data-button-kind="action" @click="edit()">
            <Plus />
            补录值班
          </button>
        </PageAction>
        <strong v-if="mine">累计 {{ list.reduce((n, r) => n + result(r).hours, 0) }} 小时</strong>
      </header>
      <div v-if="!queue" class="tools">
        <input v-if="!mine" type="search" v-model="search" placeholder="搜索姓名或学号" aria-label="姓名或学号" />
        <select v-model="state" aria-label="有效状态">
          <option value="">全部状态</option>
          <option v-for="(t, k) in statuses" :key="k" :value="k">{{ t }}</option>
        </select>
        <RangeFields v-model:from="from" v-model:to="to" />
      </div>
      <div v-if="list.length" class="grid-scroll" :class="{ 'duty-cards': !mine, reviews: queue }">
        <table>
          <thead>
            <tr>
              <th v-if="!mine">成员</th>
              <th>日期</th>
              <th>签到</th>
              <th>签退</th>
              <th>{{ queue ? "签到条件" : "有效时长" }}</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in visible" :key="r.id">
              <td v-if="!mine" class="who">
                <strong>{{ r.name }}</strong>
                <small>{{ r.studentNo }}</small>
              </td>
              <td>
                {{ r.dutyDate }}
                <small>{{ r.source === "MANUAL" ? "手动补录" : "现场签到" }}</small>
              </td>
              <td v-for="k in keys" :key="k" :data-label="parts[k]">
                {{
                  k === "checkInStatus"
                    ? r.checkInTime
                    : (r.checkOutDate && r.checkOutDate !== r.dutyDate ? r.checkOutDate + " " : "") +
                      (r.checkOutTime || "—")
                }}
                <div v-if="queue && !readOnly && r[k] === 'PENDING'" class="actions decisions">
                  <button data-button-kind="action" :aria-label="'通过' + parts[k]" @click="ask([r], k)">通过</button>
                  <button class="reject" :aria-label="'驳回' + parts[k]" @click="ask([r], k, true)">驳回</button>
                </div>
                <small v-else :class="{ danger: r[k] === 'REJECTED' }">{{ reviewed[r[k]] }}</small>
              </td>
              <td v-if="queue" class="conditions">
                {{ r.dutyDay ? "值班日" : "非值班日" }}
                <small>{{ r.withinDutyPeriod ? "时段内" : "时段外" }}</small>
              </td>
              <td v-else>
                <span
                  class="badge"
                  :class="{
                    good: result(r).state === 'VALID',
                    warn: result(r).state === 'PENDING',
                    off: result(r).state === 'INVALID',
                  }"
                >
                  {{ statuses[result(r).state] }}
                </span>
                <small>{{ result(r).hours }} 小时</small>
              </td>
              <td class="controls">
                <div class="actions">
                  <IconAction label="详情" @click="detail = r" />
                  <template v-if="!readOnly && !mine && !queue && permitted(w, r)">
                    <IconAction label="编辑" @click="edit(r)" />
                    <IconAction class="danger" label="删除" @click="edit(r, true)" />
                  </template>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="blank">{{ queue ? "暂无待审核记录" : "暂无符合条件的值班记录" }}</p>
      <Pager v-model="page" :total="list.length" :size="10" />
    </section>
    <Layer
      v-if="draft && confirm !== '删除'"
      :title="draft.id ? '修改值班记录' : '补录值班'"
      drawer
      :dirty="JSON.stringify(draft) !== base"
      @close="draft = detail = undefined"
      v-slot="{ cancel }"
    >
      <form @submit.prevent="draft.id ? (confirm = '覆盖') : submit()">
        <strong v-if="detail">{{ detail.name }} · {{ detail.studentNo }}</strong>
        <MemberLookup v-else v-model="draft.userId" />
        <label>
          签到时间
          <input v-model="draft.from" type="datetime-local" required />
        </label>
        <label>
          签退时间
          <input v-model="draft.to" type="datetime-local" />
        </label>
        <template v-if="draft.id && full">
          <div class="fields">
            <label v-for="k in keys" :key="k">
              {{ parts[k] }}审核
              <select
                v-model="draft[k === 'checkInStatus' ? 'input' : 'output']"
                :disabled="k === 'checkOutStatus' && !draft.to"
              >
                <option v-for="s in ['PENDING', 'AUTO_APPROVED', 'APPROVED', 'REJECTED'] as const" :key="s" :value="s">
                  {{ reviewed[s] }}
                </option>
              </select>
            </label>
          </div>
          <label class="inline">
            <input type="checkbox" v-model="draft.recompute" />
            按当前规则重新评估
          </label>
          <small>默认沿用签到时的规则快照。</small>
        </template>
        <p v-else class="note">保存后已有时间的环节将自动通过。未签退的记录暂不计时。</p>
        <label>
          操作原因
          <textarea v-model="draft.reason" required maxlength="300" />
        </label>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="cancel">取消</button>
          <button data-button-kind="action">保存</button>
        </footer>
      </form>
    </Layer>
    <Layer drawer v-else-if="detail && !draft" title="值班详情" @close="detail = undefined">
      <RecordStepper :rows="visible" :current="detail" @choose="detail = $event" />
      <h3>{{ detail.name }} · {{ detail.dutyDate }}</h3>
      <div class="note">
        {{ result(detail).label }} · {{ result(detail).minutes }} 分钟，计 {{ result(detail).hours }} 小时
      </div>
      <p>
        签到　{{ start(detail).replace("T", " ") }} · {{ reviewed[detail.checkInStatus] }}
        {{ detail.checkInRejectReason }}
      </p>
      <p>
        签退　{{ end(detail).replace("T", " ") || "—" }} · {{ reviewed[detail.checkOutStatus] }}
        {{ detail.checkOutRejectReason }}
      </p>
      <h3>签到时的计时规则</h3>
      <p>
        {{ detail.dutyDay ? "值班日" : "非值班日" }} · {{ detail.requireDutyDay ? "强制" : "不限制" }}
        <br />
        {{ detail.withinDutyPeriod ? "时段内" : "时段外" }} · {{ detail.requireDutyPeriod ? "强制" : "不限制" }}
      </p>
      <p v-if="!mine && detail.manualReason">调整原因　{{ detail.manualReason }}</p>
    </Layer>
    <Confirm
      :disabled="busy"
      v-if="confirm && detail && draft"
      :title="confirm + '这条值班记录？'"
      :action="'确认' + confirm"
      danger
      :error="error"
      @close="
        if (confirm === '删除') draft = detail = undefined;
        confirm = '';
        error = '';
      "
      @confirm="submit"
    >
      <p>{{ detail.name }} · {{ detail.dutyDate }}　{{ detail.checkInTime }}，变更会同步影响在场人数与统计。</p>
      <label v-if="confirm === '删除'">
        删除原因
        <textarea v-model="draft.reason" maxlength="300" />
      </label>
    </Confirm>
    <Confirm
      :disabled="busy"
      v-if="choice"
      :title="
        choice.key === 'ALL'
          ? '确认通过全部 ' + choice.rows.length + ' 条记录？'
          : (choice.reject ? '驳回' : '通过') + parts[choice.key] + '？'
      "
      :danger="choice.reject"
      :error="error"
      @close="choice = undefined"
      @confirm="submit"
    >
      <p v-if="choice.key === 'ALL'">所有分页中待审核的签到和签退都会通过。已通过或已驳回的环节保持不变。</p>
      <p v-else-if="choice.rows[0]">
        {{ choice.rows[0].name }} ·
        {{ (choice.key === "checkInStatus" ? start(choice.rows[0]) : end(choice.rows[0])).replace("T", " ") }}
      </p>
      <label v-if="choice.reject">
        驳回原因
        <textarea v-model="reason" maxlength="300" />
      </label>
    </Confirm>
  </div>
</template>
<style scoped>
.reviews .decisions {
  margin-top: 4px;
  gap: 6px;
  --ui-button-font-size: 14px;
  --ui-button-min-height: 34px;
}
.reviews .decisions button {
  min-width: 56px;
  min-height: 34px;
  padding-inline: 10px;
  font-size: 14px;
  font-weight: 500;
}
@media (pointer: coarse) {
  .reviews .decisions {
    --ui-button-min-height: 40px;
  }
  .reviews .decisions button {
    min-height: 40px;
  }
}
.reviews .decisions .reject {
  background: var(--ui-danger-bg);
  color: var(--ui-danger);
  border: 1px solid color-mix(in srgb, var(--ui-danger) 20%, transparent);
  border-radius: var(--ui-radius-control);
}
.reviews .decisions .reject:hover {
  border-color: var(--ui-danger);
}
.duty-list {
  container-type: inline-size;
}
@container (min-width: 640px) and (max-width: 780px) {
  .reviews :is(td, th) {
    padding-inline: 6px;
  }
  .reviews .decisions button {
    min-width: 52px;
    padding-inline: 8px;
  }
}
@container (max-width: 639px) {
  .work .duty-cards {
    overflow: visible;
    margin: 0;
    padding: 0;
  }
  .duty-cards table,
  .duty-cards tbody {
    display: block;
  }
  .duty-cards thead {
    display: none;
  }
  .duty-cards tr {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 14px 8px;
    padding: 16px 0;
    position: relative;
    border-top: 1px solid var(--soft-line);
  }
  .duty-cards td {
    display: block;
    white-space: normal;
    padding: 0;
    border: 0;
    overflow-wrap: anywhere;
  }
  .reviews td[data-label] {
    grid-column: 1 / -1;
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    row-gap: 6px;
  }
  .reviews td[data-label] small,
  .reviews td .decisions {
    margin: 0 0 0 auto;
  }
  .reviews .decisions button {
    min-width: 68px;
  }
  .duty-cards td[data-label]::before {
    content: attr(data-label);
    color: var(--theme-muted);
    font-size: 12px;
    margin-right: 8px;
  }
  .duty-cards .controls {
    display: flex;
    align-items: center;
    justify-content: end;
  }
  .duty-cards td .actions {
    flex-wrap: wrap;
    gap: 9px;
  }
  .duty-cards tr:hover td {
    background: none;
  }
}
</style>
