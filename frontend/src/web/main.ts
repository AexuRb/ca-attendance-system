import { createApp } from "vue";
import "../appearance/shared-design.css";
import "../appearance/palettes.css";
import "../appearance/refinements.css";
import "../shared/ui/buttons.css";
import LocalApp from "./preview/LocalApp.vue";

if (location.protocol === "https:") createApp(LocalApp, { live: true }).mount("#app");
else document.getElementById("app")!.textContent = "请使用 HTTPS 地址访问系统。";
