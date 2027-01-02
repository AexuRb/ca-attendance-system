import { createApp } from "vue";
import "../../appearance/shared-design.css";
import "../../appearance/palettes.css";
import "../../appearance/refinements.css";
import "../../shared/ui/buttons.css";
const entry = document.querySelector("meta[name=ca-demo]")
  ? import("./FrameworkPreview.vue")
  : import("./LocalApp.vue");

entry.then(({ default: app }) => createApp(app).mount("#app"));
