import { ref, watch } from "vue";

// Only visual preferences. The shell remains usable if storage is unavailable.
export function usePreference(key: string, fallback = "") {
  const value = ref(fallback);
  const name = "ca.web." + key;
  try {
    value.value = localStorage.getItem(name) ?? fallback;
  } catch { /* Storage blocked */ }
  watch(value, next => {
    try {
      localStorage.setItem(name, next);
    } catch { /* Session only */ }
  });
  return value;
}
