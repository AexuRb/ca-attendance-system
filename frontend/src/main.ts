import { createApp } from "vue";
import App from "./App.vue";
import { router } from "./app/router";
import { initializeAppearance } from "./appearance/appearanceStore";
import { useSession } from "./app/session";
import { checkStoredSession, setUnauthorizedHandler } from "./shared/api";
import { createNavigationRecovery, navigationRecoveryKey } from "./app/navigationRecovery";
import "./appearance/shared-design.css";
import "./appearance/refinements.css";
import "./appearance/palettes.css";
import "./shared/ui/buttons.css";
import "./shared/ui/dialogs.css";
import "./shared/ui/member-picker.css";

async function start() {
  await initializeAppearance();
  setUnauthorizedHandler((reason) => {
    const session = useSession();
    session.expireSession(reason);
    // Startup owns its original destination until entry/session checks finish.
    if (!session.state.ready) return;
    const current = router.currentRoute.value;
    if (current.name === "kiosk") return;
    const query: Record<string, string> = { reason };
    if (current.meta.auth) query.next = current.fullPath;
    void router.replace({ name: "login", query });
  });
  window.addEventListener("storage", () => checkStoredSession());

  const recovery = createNavigationRecovery(router);
  createApp(App).provide(navigationRecoveryKey, recovery).use(router).mount("#app");
}

void start();
