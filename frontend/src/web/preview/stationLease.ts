import { ref, onMounted, onBeforeUnmount } from "vue";

// Local preview only. Real devices must acquire and renew their lease on the server.
export function useStationLease(id: string) {
  const state = ref<"waiting" | "active" | "busy" | "unsupported">("waiting");
  let release: (() => void) | undefined;
  let generation = 0;
  async function acquire(takeover = false) {
    if (!navigator.locks) {
      state.value = "unsupported";
      return;
    }
    const attempt = ++generation;
    state.value = "waiting";
    try {
      await navigator.locks.request(
        "ca.preview.station." + id,
        takeover ? { steal: true } : { ifAvailable: true },
        (lock) => {
          if (generation !== attempt) return;
          if (!lock) {
            state.value = "busy";
            return;
          }
          state.value = "active";
          return new Promise<void>((resolve) => {
            release = resolve;
          });
        },
      );
    } catch {
      if (generation === attempt) state.value = "busy";
    } finally {
      if (generation === attempt) release = undefined;
    }
  }
  function leave() {
    generation++;
    release?.();
    release = undefined;
    state.value = "waiting";
  }
  const resume = (event: PageTransitionEvent) => {
    if (event.persisted) void acquire();
  };
  onMounted(() => {
    void acquire();
    window.addEventListener("pagehide", leave);
    window.addEventListener("pageshow", resume);
  });
  onBeforeUnmount(() => {
    leave();
    window.removeEventListener("pagehide", leave);
    window.removeEventListener("pageshow", resume);
  });
  return { state, acquire };
}
