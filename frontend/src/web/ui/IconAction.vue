<script setup lang="ts">
import { ClipboardCheck, Download, Eye, History, KeyRound, ListChecks, ListX, LogOut, MessageSquareText, Pencil, RotateCcw, Settings2, Trash2, Undo2, Unlock, UserCheck, UserX, X } from "@lucide/vue";

const icons = {
  "编辑": Pencil,
  "编辑培训": Pencil,
  "详情": Eye,
  "查看": Eye,
  "明细": Eye,
  "删除": Trash2,
  "永久删除": Trash2,
  "删除培训": Trash2,
  "删除成员": Trash2,
  "管理": Settings2,
  "登记考核": ClipboardCheck,
  "撤回": Undo2,
  "下载": Download,
  "恢复": History,
  "重置": RotateCcw,
  "恢复默认": RotateCcw,
  "重置密码": KeyRound,
  "解除锁定": Unlock,
  "批量启用": UserCheck,
  "批量停用": UserX,
  "取消选择": X,
  "备注": MessageSquareText,
  "撤销登录": LogOut,
  "全选": ListChecks,
  "清空选择": ListX,
};
defineProps<{ label: keyof typeof icons }>();
</script>
<template>
  <button type="button" class="icon-btn row-icon" :title="label" :aria-label="label">
    <component :is="icons[label]" aria-hidden="true" />
  </button>
</template>
<style scoped>
.work .row-icon {
  flex: none;
  width: 34px;
  height: 34px;
  color: var(--theme-accent);
  border-radius: 10px;
}
.work .row-icon.danger { color: var(--ui-danger); }
.work .row-icon.danger:hover { background: var(--ui-danger-bg); }
@media (pointer: coarse) {
  .work .row-icon { width: 40px; height: 40px; }
}
</style>
