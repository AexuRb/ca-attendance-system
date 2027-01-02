<script setup lang="ts">
import IconAction from "../ui/IconAction.vue";
import { accountApi, publicApi } from "../api/access";
import type { AppearanceId } from "../../appearance/appearanceTypes";
import { computed, ref } from "vue";
import { GraduationCap, Palette, UserRound } from "@lucide/vue";
import type { Destination } from "../navigation";
import { roleLabel } from "../../app/adminNavigation";
import { appearanceOptions } from "../../appearance/appearanceOptions";
import { resolveAppearance } from "../../appearance/appearanceRegistry";
import { useWorkspace } from "../preview/workspace";
import { normalizePerson } from "./records";
import { message, roundHours, sliced, useGuard, usePage, contains } from "../ui/work";
import { trainingRows } from "./statistics";
import type { previewSettings } from "../preview/settingsPreview";
import AboutSystem from "../settings/AboutSystem.vue";
import CreditsPanel from "../settings/CreditsPanel.vue";
import AuditRecords from "./AuditRecords.vue";
import OnlineList from "./OnlineList.vue";
import PasswordForm from "./PasswordForm.vue";
import Confirm from "../ui/Confirm.vue";
import RangeFields from "../ui/RangeFields.vue";
import Pager from "../ui/Pager.vue";
import RecordStepper from "../ui/RecordStepper.vue";
import Layer from "../ui/Layer.vue";
const { section, settings } = defineProps<{ section: Destination; settings?: ReturnType<typeof previewSettings> }>();
const w = useWorkspace(),
  d = w.data,
  me = w.who();
const info = ref(settings?.publicInfo());
type PublicInfo = NonNullable<typeof info.value>;
if (w.server && section === "ABOUT") {
  void Promise.all([
    w.server<PublicInfo["about"]>("settings/about"),
    publicApi.brand(),
    w.server<PublicInfo["credits"]>("settings/credits"),
  ])
    .then(([about, brand, credits]) => {
      info.value = { about, brand, credits };
    })
    .catch((e) => w.notify(message(e)));
}
const from = ref(""),
  to = ref(""),
  search = ref(""),
  error = ref("");
const list = computed(() =>
  trainingRows(w, me.id, from.value, to.value).filter((r) => contains(search.value, r.title, r.location)),
);
const detail = ref<(typeof list.value)[number]>(),
  page = usePage(search, from, to);
const historyVersion = ref(0);
const history = computed(() => d.history.filter((h) => h.userId === me.id));
const profile = ref({ ...me }),
  reset = ref(false);
const dirty = computed(() => section === "MY_DETAILS" && JSON.stringify(profile.value) !== JSON.stringify(me));
const passwordForm = ref<InstanceType<typeof PasswordForm>>();
const { leaving, guard, answer } = useGuard(() => dirty.value || !!passwordForm.value?.dirty);
defineExpose({ guard });
const prefs = computed(() => d.prefs[me.id] ?? { theme: "", motion: "" });
const api = w.server ? accountApi(w.server) : undefined,
  busy = ref(false);
const emit = defineEmits<{ palette: [theme: string] }>();
const readOnly = w.readOnly && !api;
async function update() {
  if (busy.value) return;
  busy.value = true;
  try {
    if (!api) w.write();
    const { phone, qq, major } = normalizePerson(profile.value);
    if (api) await api.profile({ phone, qq, major });
    Object.assign(me, { phone, qq, major, revision: me.revision + 1 });
    profile.value = { ...me };
    error.value = "";
    w.saved("个人资料", "修改资料", "更新联系方式");
    if (api) await w.refresh();
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
async function preference(theme: string, motion: string) {
  if (busy.value) return;
  busy.value = true;
  try {
    if (api) {
      const value = await api.preferences({
        theme: (theme || null) as AppearanceId | null,
        animations: motion ? motion === "on" : null,
      });
      emit("palette", value.effectiveTheme);
      error.value = "";
    } else w.write();
    d.prefs[me.id] = { theme, motion };
    reset.value = false;
    w.saved("个人偏好", "设置偏好", theme || "跟随系统");
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div v-if="section === 'ABOUT' && info" class="web-settings">
    <AboutSystem :about="info.about" :brand="info.brand" :editing="false">
      <CreditsPanel v-model="info.credits" :developer="info.about.developer" :editing="false" :busy="false" :changed="false" :admin="false" error="" />
    </AboutSystem>
  </div>
  <div v-else-if="section === 'ABOUT'" class="work" aria-busy="true">正在读取系统信息…</div>
  <div class="work personal-work" :class="{ split: section === 'SECURITY', profile: section === 'MY_DETAILS' }" v-else>
    <section v-if="section === 'MY_TRAINING'" class="web-card stack">
      <header class="bar">
        <h2>
          <GraduationCap />
          参与的培训
        </h2>
        <strong>
          {{ list.filter((r) => r.hours > 0).length }} 次 ·
          {{ roundHours(list.reduce((sum, r) => sum + r.hours, 0)) }} 小时
        </strong>
      </header>
      <div class="tools">
        <input type="search" placeholder="搜索培训或地点" aria-label="搜索培训" v-model="search" />
        <RangeFields v-model:from="from" v-model:to="to" />
      </div>
      <article v-for="r in sliced(list, page)" :key="r.id" class="bar note">
        <div>
          <h3>{{ r.title }}</h3>
          <small>{{ r.date }} · {{ r.location || "地点未填" }}</small>
        </div>
        <div class="inline">
          <span class="badge">{{ r.hours }} 小时</span>
          <IconAction label="详情" @click="detail = r" />
        </div>
      </article>
      <p v-if="!list.length" class="blank">该范围内没有参与记录</p>
      <Pager v-model="page" :total="list.length" :size="10" />
      <Layer drawer v-if="detail" :title="detail.title" @close="detail = undefined">
        <RecordStepper :rows="sliced(list, page)" :current="detail" @choose="detail = $event" />
        <p>{{ detail.date }}　{{ detail.location }}</p>
        <p>主讲　{{ d.sessions.find((s) => s.id === detail?.id)?.speaker || "未填" }}</p>
        <p>{{ d.sessions.find((s) => s.id === detail?.id)?.description }}</p>
        <strong>我的时长 · {{ detail.hours }} 小时</strong>
        <p v-if="detail.remark">{{ detail.remark }}</p>
      </Layer>
    </section>
    <section v-if="section === 'MY_DETAILS'" class="web-card stack">
      <header class="bar">
        <h2>
          <UserRound />
          {{ me.name }}
        </h2>
        <span class="badge">{{ roleLabel(me.role) }}</span>
      </header>
      <p>学号　{{ me.studentNo }}　 · 　{{ me.grade || "年级未填" }}</p>
      <form @submit.prevent="update">
        <label>
          学院
          <input :readonly="readOnly" maxlength="128" v-model.trim="profile.major" />
        </label>
        <div class="fields">
          <label>
            手机号
            <input :readonly="readOnly" type="tel" maxlength="11" v-model.trim="profile.phone" />
          </label>
          <label>
            QQ
            <input :readonly="readOnly" inputmode="numeric" maxlength="20" v-model.trim="profile.qq" />
          </label>
        </div>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer v-if="!readOnly">
          <button
            type="button"
            data-button-kind="entry"
            :disabled="!dirty"
            @click="
              profile = { ...me };
              error = '';
            "
          >
            撤销修改
          </button>
          <button data-button-kind="action" :disabled="!dirty">保存资料</button>
        </footer>
      </form>
    </section>
    <section v-if="section === 'PREFERENCES'" class="web-card stack">
      <header class="bar">
        <h2>
          <Palette />
          个人配色
        </h2>
        <IconAction label="恢复默认" @click="reset = true" />
      </header>
      <div class="preferences">
        <button data-button-kind="entry" :aria-pressed="!prefs.theme" @click="preference('', prefs.motion)">
          跟随系统
        </button>
        <button
          v-for="o in appearanceOptions"
          :key="o.id"
          data-button-kind="entry"
          :aria-pressed="prefs.theme === o.id"
          :data-palette-preview="resolveAppearance(o.id).palette"
          @click="preference(o.id, prefs.motion)"
        >
          <i />
          {{ o.label }}
        </button>
      </div>
      <label>
        界面动效
        <select
          aria-label="界面动效"
          :value="prefs.motion"
          @change="preference(prefs.theme, ($event.target as HTMLSelectElement).value)"
        >
          <option value="">跟随系统</option>
          <option value="on">开启</option>
          <option value="off">关闭</option>
        </select>
      </label>
      <small>偏好随当前账号生效，登录页和签到台始终使用全局主题。</small>
      <p v-if="error" role="alert">{{ error }}</p>
      <Confirm v-if="reset" title="恢复个人默认设置？" @close="reset = false" @confirm="preference('', '')">
        <p>个人配色和动效将跟随系统。</p>
      </Confirm>
    </section>
    <template v-if="section === 'SECURITY'">
      <section class="web-card stack"><PasswordForm ref="passwordForm" @done="d.signOut = '密码已修改，请重新登录'" /></section>
      <OnlineList @changed="historyVersion++" />
      <AuditRecords v-if="w.server" :key="historyVersion" :client="w.server" mine />
      <section v-else class="web-card stack">
        <h2>登录历史</h2>
        <div v-for="(h, i) in history.slice(0, 50)" :key="i" class="bar">
          <span>{{ h.action }} · {{ h.agent }}</span>
          <small>{{ h.time }}</small>
        </div>
        <p v-if="!history.length">暂无登录历史</p>
      </section>
    </template>
    <Confirm v-if="leaving" :title="section === 'SECURITY' ? '放弃未保存的密码修改？' : '放弃未保存的资料？'" danger @close="answer(false)" @confirm="answer(true)" />
  </div>
</template>
<style scoped>
@container workspace (min-width: 850px) {
  .personal-work.split {
    grid-template-columns: minmax(0, 1.35fr) minmax(320px, 1fr);
    align-items: start;
  }
  .split > section:first-child {
    grid-row: span 2;
  }
}
.personal-work article.bar.note {
  background: transparent;
  border-radius: 0;
  border-top: 1px solid var(--soft-line);
  padding: 14px 0 0;
}
.personal-work.profile {
  width: min(100%, 760px);
  justify-self: center;
}
.preferences {
  display: grid;
  gap: 12px;
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.preferences button {
  height: 66px;
  gap: 10px;
}
.preferences button[aria-pressed="true"] {
  --ui-button-fill: var(--web-group);
  --ui-button-border: var(--theme-accent);
  --ui-button-shadow: inset 0 0 0 1px var(--theme-accent);
}
.preferences i {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: linear-gradient(145deg, var(--theme-tint), var(--theme-accent) 65%);
  box-shadow:
    inset 0 0 0 1px var(--web-hairline),
    0 1px 3px #11223314;
}
@container workspace (max-width: 615px) {
  .preferences {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
