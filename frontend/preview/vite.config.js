// Keep the local preview out of the desktop build and its tracked resources.
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { resolve } from "node:path";

export default defineConfig({
  root: import.meta.dirname,
  publicDir: resolve(import.meta.dirname, "../public"),
  plugins: [vue()],
  build: {
    outDir: resolve(import.meta.dirname, "../../backend/target/framework-assets"),
    emptyOutDir: true,
  },
});
