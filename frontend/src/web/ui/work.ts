import { onBeforeUnmount, ref, watch, type Ref } from "vue";

export function dayKey(offset = 0, date = Date.now()) {
  return new Date(date + 28800000 + offset * 86400000).toISOString().slice(0, 10);
}
export function timeKey(date = Date.now()) {
  return new Date(date + 28800000).toISOString().slice(11, 16);
}
export function stamp(date = Date.now()) {
  return dayKey(0, date) + " " + timeKey(date);
}
export function localDate(value: string) {
  return Date.parse(value + "+08:00");
}
export function sliced<T>(rows: T[], page: number, size = 10) {
  return rows.slice((page - 1) * size, page * size);
}
export function roundHours(value: number) {
  return Math.round(value * 100) / 100;
}
export function totalHours(rows: { durationHours: number }[]) {
  return roundHours(rows.reduce((sum, row) => sum + row.durationHours, 0));
}
export function contains(term: string, ...texts: (string | undefined)[]) {
  const filter = term.trim().toLowerCase();
  return !filter || texts.some((value) => value?.toLowerCase().includes(filter));
}
export function between(day: string, from: string, to: string) {
  return (!from || from <= day) && (!to || day <= to);
}
export function usePage(...filters: Ref[]) {
  const page = ref(1);
  watch(filters, () => (page.value = 1));
  return page;
}
export function message(e: unknown) {
  return e instanceof BusinessError ? e.message : "暂时无法完成操作，请稍后重试。";
}
export class BusinessError extends Error {}
export function requireThat(ok: unknown, text: string): asserts ok {
  if (!ok) throw new BusinessError(text);
}
export function useGuard(dirty: () => boolean) {
  const leaving = ref(false);
  let pending: (() => void) | undefined;
  function guard(action: () => void) {
    if (!dirty()) return action();
    pending = action;
    leaving.value = true;
  }
  function answer(discard: boolean) {
    const action = pending;
    pending = undefined;
    leaving.value = false;
    if (discard) action?.();
  }
  function warn(e: BeforeUnloadEvent) {
    if (dirty()) e.preventDefault();
  }
  window.addEventListener("beforeunload", warn);
  onBeforeUnmount(() => window.removeEventListener("beforeunload", warn));
  return { leaving, guard, answer };
}
